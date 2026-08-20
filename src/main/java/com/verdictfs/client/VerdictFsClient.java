package com.verdictfs.client;

import com.verdictfs.core.ReedSolomon;
import com.verdictfs.protocol.AvidFp;
import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;
import com.verdictfs.server.dto.Dtos.DisperseRequest;
import com.verdictfs.server.dto.Dtos.FpccDto;
import com.verdictfs.server.dto.Dtos.FragmentDto;
import com.verdictfs.server.dto.Dtos.RetrieveResponse;
import com.verdictfs.server.dto.Dtos.StatusResponse;

import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-side dispersal and retrieval for VerdictFS, built on Spring's
 * blocking RestClient.
 *
 * Dispersal: RS-encode the object into n fragments, build the FPCC, POST each
 * fragment + the shared FPCC to its server.
 *
 * Retrieval: gather fragments from all servers, require f+1 servers to agree
 * on the same FPCC digest before trusting any of them, verify each candidate
 * fragment against that FPCC, and decode from the first m that pass. A server
 * that returns a corrupted fragment fails verification and is discarded -
 * this is the check that makes retrieval Byzantine-fault-tolerant.
 *
 * Calls to the 5 servers are made one after another rather than in parallel.
 * With only 5 servers and calls that fail fast (a dead server refuses the
 * connection immediately, it doesn't hang), the extra latency is a few
 * milliseconds - not worth a thread pool for a project this size.
 */
public class VerdictFsClient {

    private final List<String> serverUrls;
    private final int n;
    private final int m;
    private final RestClient restClient;

    public VerdictFsClient(List<String> serverUrls, int n, int m, RestClient restClient) {
        this.serverUrls = serverUrls;
        this.n = n;
        this.m = m;
        this.restClient = restClient;
    }

    public int n() { return n; }
    public int m() { return m; }
    public int serverCount() { return serverUrls.size(); }

    // ------------------------------------------------------------------
    // Diagnostics
    // ------------------------------------------------------------------

    public static final class ServerRetrieveResult {
        public final int server;
        public final boolean reachable;
        public final boolean hadFragment;
        public final boolean fpccVerified;
        public boolean used;

        public ServerRetrieveResult(int server, boolean reachable, boolean hadFragment,
                                    boolean fpccVerified, boolean used) {
            this.server = server;
            this.reachable = reachable;
            this.hadFragment = hadFragment;
            this.fpccVerified = fpccVerified;
            this.used = used;
        }
    }

    public static final class GetResult {
        public final byte[] data;
        public final String key;
        public final List<ServerRetrieveResult> serverResults;
        public GetResult(byte[] data, String key, List<ServerRetrieveResult> serverResults) {
            this.data = data;
            this.key = key;
            this.serverResults = serverResults;
        }
    }

    // ------------------------------------------------------------------
    // PUT
    // ------------------------------------------------------------------

    /** Disperse a single object (one chunk) under `key`. */
    public void put(String key, byte[] data) {
        List<byte[]> fragments = AvidFp.encodeFragment(data, n, m);
        FPCC fpcc = AvidFp.buildFpcc(fragments, n, m);
        FpccDto fpccDto = FpccDto.from(fpcc);

        int failed = 0;
        for (int i = 0; i < serverUrls.size(); i++) {
            DisperseRequest req = new DisperseRequest();
            req.key = key;
            req.fragment = FragmentDto.from(new Fragment(i, fragments.get(i), data.length));
            req.fpcc = fpccDto;
            try {
                restClient.post()
                        .uri(serverUrls.get(i) + "/disperse")
                        .body(req)
                        .retrieve()
                        .toBodilessEntity();
            } catch (Exception e) {
                failed++;
            }
        }

        if (failed > n - m) {
            throw new RuntimeException("Too many servers unreachable: " + failed + "/" + n);
        }
    }

    // ------------------------------------------------------------------
    // GET
    // ------------------------------------------------------------------

    public GetResult get(String key) {
        int f = (n - m) / 2;
        List<ServerRetrieveResult> srvResults = new ArrayList<>();

        // Gather /retrieve from every server.
        List<RetrieveResponse> responses = new ArrayList<>();
        for (String url : serverUrls) {
            try {
                responses.add(restClient.get()
                        .uri(url + "/retrieve/" + encode(key))
                        .retrieve()
                        .body(RetrieveResponse.class));
            } catch (Exception e) {
                responses.add(null);
            }
        }

        // Parse responses into records.
        List<Map<String, Object>> records = new ArrayList<>();
        for (int i = 0; i < responses.size(); i++) {
            RetrieveResponse r = responses.get(i);
            if (r == null) {
                srvResults.add(new ServerRetrieveResult(i, false, false, false, false));
                continue;
            }
            if (!r.stored || r.fragment == null) {
                srvResults.add(new ServerRetrieveResult(i, true, false, false, false));
                continue;
            }
            Fragment frag = r.fragment.toModel();
            FPCC fpcc = r.fpcc.toModel();
            byte[] digest = AvidFp.computeFpccDigest(fpcc);

            Map<String, Object> rec = new HashMap<>();
            rec.put("server", i);
            rec.put("fragIndex", frag.index);
            rec.put("fragData", frag.data);
            rec.put("originalLen", frag.originalLen);
            rec.put("fpcc", fpcc);
            rec.put("digest", hex(digest));
            records.add(rec);
        }

        // Require f+1 servers agreeing on the same FPCC digest before trusting any.
        Map<String, Integer> digestCounts = new HashMap<>();
        for (Map<String, Object> r : records) {
            digestCounts.merge((String) r.get("digest"), 1, Integer::sum);
        }
        String chosenDigest = null;
        int best = 0;
        for (Map.Entry<String, Integer> e : digestCounts.entrySet()) {
            if (e.getValue() >= f + 1 && e.getValue() > best) {
                best = e.getValue();
                chosenDigest = e.getKey();
            }
        }
        if (chosenDigest == null) {
            throw new RuntimeException(
                    "Cannot find f+1=" + (f + 1) + " servers agreeing on an FPCC for key=" + key);
        }

        FPCC chosenFpcc = null;
        for (Map<String, Object> r : records) {
            if (r.get("digest").equals(chosenDigest)) {
                chosenFpcc = (FPCC) r.get("fpcc");
                break;
            }
        }

        // Verify each candidate fragment; decode from the first m that pass.
        List<ReedSolomon.Frag> fragments = new ArrayList<>();
        int originalLen = -1;

        for (Map<String, Object> r : records) {
            int server = (Integer) r.get("server");
            if (!r.get("digest").equals(chosenDigest)) {
                srvResults.add(new ServerRetrieveResult(server, true, true, false, false));
                continue;
            }
            int fragIndex = (Integer) r.get("fragIndex");
            byte[] fragData = (byte[]) r.get("fragData");
            int origLen = (Integer) r.get("originalLen");

            Fragment frag = new Fragment(fragIndex, fragData, origLen);
            boolean verified = AvidFp.verifyFragment(frag, chosenFpcc, fragIndex, n, m);

            boolean used = false;
            if (verified && fragments.size() < m) {
                fragments.add(new ReedSolomon.Frag(fragIndex, fragData));
                used = true;
                if (originalLen < 0 && origLen > 0) {
                    originalLen = origLen;
                }
            }
            srvResults.add(new ServerRetrieveResult(server, true, true, verified, used));
        }

        if (fragments.size() < m) {
            throw new RuntimeException("Not enough verified fragments for key=" + key
                    + ": got " + fragments.size() + ", need " + m);
        }

        byte[] data = AvidFp.decodeFragments(fragments, n, m, originalLen);
        return new GetResult(data, key, srvResults);
    }

    // ------------------------------------------------------------------
    // status
    // ------------------------------------------------------------------

    public List<Map<String, Object>> status(String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < serverUrls.size(); i++) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("server", i);
            try {
                StatusResponse resp = restClient.get()
                        .uri(serverUrls.get(i) + "/status/" + encode(key))
                        .retrieve()
                        .body(StatusResponse.class);
                if (resp == null) {
                    s.put("stored", false);
                    s.put("echo_count", 0);
                    s.put("ready_count", 0);
                    s.put("verified", false);
                } else {
                    s.put("stored", resp.stored);
                    s.put("echo_count", resp.echoCount);
                    s.put("ready_count", resp.readyCount);
                    s.put("verified", resp.verified);
                }
            } catch (Exception e) {
                // 404 (key not present yet) or unreachable -> treat as pending
                s.put("stored", false);
                s.put("echo_count", 0);
                s.put("ready_count", 0);
                s.put("verified", false);
            }
            out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static String encode(String key) {
        StringBuilder sb = new StringBuilder();
        for (String part : key.split("/", -1)) {
            if (sb.length() > 0) sb.append('/');
            sb.append(URLEncoder.encode(part, StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
        return sb.toString();
    }
}
