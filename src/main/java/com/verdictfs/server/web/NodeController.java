package com.verdictfs.server.web;

import com.verdictfs.protocol.AvidFp;
import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;
import com.verdictfs.server.ObjectStore;
import com.verdictfs.server.PeerBroadcaster;
import com.verdictfs.server.ServerState;
import com.verdictfs.server.ServerState.KeyState;
import com.verdictfs.server.dto.Dtos.*;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UrlPathHelper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Server-side AVID-FP state machine, exposed as REST endpoints.
 *
 * The protocol is a Bracha-style reliable broadcast layered on FPCC
 * verification:
 *   POST /disperse  verify our fragment against the FPCC, then broadcast ECHO
 *   POST /echo      count echoes; at n-f, broadcast READY
 *   POST /ready     count readys; amplify at f+1, commit to store at 2f+1
 *   GET  /retrieve/{key}  return this node's stored fragment + FPCC
 *   GET  /status/{key}    inspect echo/ready/stored state (debug)
 *   POST /corrupt/{key}   flip bytes, mark unstored (Byzantine test)
 *   POST /lie/{key}       corrupt bytes but keep stored=true (lying-server test)
 *   POST /reset/{key}     wipe a key
 *   GET  /health          liveness
 *
 * Keys can contain '/', so the key-bearing paths use a wildcard and pull the
 * decoded remainder from the request path.
 */
@RestController
public class NodeController {

    private static final Logger log = LoggerFactory.getLogger(NodeController.class);
    private static final UrlPathHelper PATH_HELPER = new UrlPathHelper();

    private final ServerState state;
    private final ObjectStore store;
    private final PeerBroadcaster broadcaster;

    public NodeController(ServerState state, ObjectStore store, PeerBroadcaster broadcaster) {
        this.state = state;
        this.store = store;
        this.broadcaster = broadcaster;
    }

    // ------------------------------------------------------------------
    // Health
    // ------------------------------------------------------------------

    @GetMapping("/health")
    public HealthResponse health() {
        HealthResponse r = new HealthResponse();
        r.serverId = state.serverId;
        return r;
    }

    // ------------------------------------------------------------------
    // Phase 1: disperse
    // ------------------------------------------------------------------

    @PostMapping("/disperse")
    public Map<String, Object> disperse(@RequestBody DisperseRequest req) {
        Fragment fragment = req.fragment.toModel();
        FPCC fpcc = req.fpcc.toModel();

        KeyState ks = state.getOrCreate(req.key);
        ks.lock.lock();
        try {
            if (ks.stored) {
                return ok("already_stored", req.key);
            }

            ks.fragment = fragment;
            ks.fpcc = fpcc;
            ks.fpccDigest = AvidFp.computeFpccDigest(fpcc);

            boolean verified = AvidFp.verifyFragment(fragment, fpcc, state.serverId, state.n, state.m);
            if (!verified) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fragment verification failed");
            }
            ks.verified = true;

            if (!ks.echoed) {
                ks.echoed = true;
                broadcaster.broadcast("/echo",
                        new EchoMessage(state.serverId, req.key, ks.fpccDigest));
            }
        } finally {
            ks.lock.unlock();
        }
        return ok("accepted", req.key);
    }

    // ------------------------------------------------------------------
    // Phase 2: echo
    // ------------------------------------------------------------------

    @PostMapping("/echo")
    public Map<String, Object> echo(@RequestBody EchoMessage msg) {
        KeyState ks = state.getOrCreate(msg.key);
        ks.lock.lock();
        try {
            ks.echoSet.add(msg.senderId);
            if (ks.fpccDigest == null) {
                ks.fpccDigest = msg.fpccDigest;   // echo may arrive before /disperse completes
            }
            maybeSendReady(msg.key, ks);
        } finally {
            ks.lock.unlock();
        }
        return ok("ok", msg.key);
    }

    // ------------------------------------------------------------------
    // Phase 3: ready
    // ------------------------------------------------------------------

    @PostMapping("/ready")
    public Map<String, Object> ready(@RequestBody ReadyMessage msg) {
        KeyState ks = state.getOrCreate(msg.key);
        ks.lock.lock();
        try {
            ks.readySet.add(msg.senderId);
            if (ks.fpccDigest == null) {
                ks.fpccDigest = msg.fpccDigest;
            }
            maybeSendReady(msg.key, ks);
            maybeStore(msg.key, ks);
        } finally {
            ks.lock.unlock();
        }
        return ok("ok", msg.key);
    }

    /** Send READY once, when verified and (n-f echoes OR f+1 readys). Under ks.lock. */
    private void maybeSendReady(String key, KeyState ks) {
        if (ks.readySent) {
            return;
        }
        boolean enoughEchos = ks.echoSet.size() >= state.echoThreshold();
        boolean enoughReadys = ks.readySet.size() >= state.readyThreshold();
        if (ks.verified && (enoughEchos || enoughReadys)) {
            ks.readySent = true;
            broadcaster.broadcast("/ready",
                    new ReadyMessage(state.serverId, key, ks.fpccDigest));
        }
    }

    /** Commit to the store once 2f+1 readys have been collected. Under ks.lock. */
    private void maybeStore(String key, KeyState ks) {
        if (!ks.stored && ks.readySet.size() >= state.storeThreshold()) {
            store.put(key, ks.fragment, ks.fpcc);
            ks.stored = true;
            log.info("server {} stored key={}", state.serverId, key);
        }
    }

    // ------------------------------------------------------------------
    // Retrieval
    // ------------------------------------------------------------------

    @GetMapping("/retrieve/**")
    public RetrieveResponse retrieve(HttpServletRequest request) {
        String key = keyFromPath(request, "/retrieve/");
        RetrieveResponse resp = new RetrieveResponse();
        resp.key = key;

        KeyState ks = state.get(key);
        if (ks != null && ks.stored && ks.fragment != null) {
            resp.fragment = FragmentDto.from(ks.fragment);
            resp.fpcc = FpccDto.from(ks.fpcc);
            resp.stored = true;
            return resp;
        }

        ObjectStore.StoredObject persisted = store.get(key);
        if (persisted != null) {
            resp.fragment = persisted.fragment;
            resp.fpcc = persisted.fpcc;
            resp.stored = true;
            return resp;
        }

        resp.stored = false;
        return resp;
    }

    // ------------------------------------------------------------------
    // Status
    // ------------------------------------------------------------------

    @GetMapping("/status/**")
    public StatusResponse status(HttpServletRequest request) {
        String key = keyFromPath(request, "/status/");
        KeyState ks = state.get(key);
        if (ks == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Key not found");
        }
        StatusResponse s = new StatusResponse();
        s.key = key;
        s.stored = ks.stored;
        s.echoCount = ks.echoSet.size();
        s.readyCount = ks.readySet.size();
        s.verified = ks.verified;
        return s;
    }

    // ------------------------------------------------------------------
    // Byzantine-testing endpoints
    // ------------------------------------------------------------------

    @PostMapping("/corrupt/**")
    public Map<String, Object> corrupt(HttpServletRequest request) {
        String key = keyFromPath(request, "/corrupt/");
        KeyState ks = state.get(key);
        if (ks == null || !ks.stored || ks.fragment == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Key not found or not stored");
        }
        ks.lock.lock();
        try {
            byte[] bad = ks.fragment.data.clone();
            bad[0] ^= 0xFF;
            if (bad.length > 1) bad[1] ^= 0xFF;
            ks.fragment = new Fragment(ks.fragment.index, bad, ks.fragment.originalLen);
            ks.stored = false;
            ks.verified = false;
        } finally {
            ks.lock.unlock();
        }
        log.warn("DEBUG corrupted key={} on server {}", key, state.serverId);
        return debugResult("corrupted", key);
    }

    @PostMapping("/lie/**")
    public Map<String, Object> lie(HttpServletRequest request) {
        String key = keyFromPath(request, "/lie/");
        KeyState ks = state.get(key);
        if (ks == null || !ks.stored || ks.fragment == null) {
            ObjectStore.StoredObject persisted = store.get(key);
            if (persisted == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Key not found or not stored");
            }
            ks = state.getOrCreate(key);
            ks.fragment = persisted.fragment.toModel();
            ks.fpcc = persisted.fpcc.toModel();
            ks.stored = true;
        }
        ks.lock.lock();
        try {
            byte[] bad = ks.fragment.data.clone();
            for (int i = 0; i < bad.length; i += 4) {
                bad[i] ^= (byte) 0b10101010;
            }
            ks.fragment = new Fragment(ks.fragment.index, bad, ks.fragment.originalLen);
            // stored stays true - server lies but remains in the retrieval pool
        } finally {
            ks.lock.unlock();
        }
        log.warn("DEBUG server {} is now lying for key={}", state.serverId, key);
        return debugResult("lying", key);
    }

    @PostMapping("/reset/**")
    public Map<String, Object> reset(HttpServletRequest request) {
        String key = keyFromPath(request, "/reset/");
        state.remove(key);
        store.delete(key);
        return debugResult("reset", key);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Extract the decoded, possibly slash-containing key after the given prefix. */
    private static String keyFromPath(HttpServletRequest request, String prefix) {
        String path = PATH_HELPER.getPathWithinApplication(request);
        int idx = path.indexOf(prefix);
        String raw = idx >= 0 ? path.substring(idx + prefix.length()) : path;
        return PATH_HELPER.decodeRequestString(request, raw);
    }

    private Map<String, Object> debugResult(String status, String key) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("server", state.serverId);
        m.put("key", key);
        return m;
    }

    private static Map<String, Object> ok(String status, String key) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("key", key);
        return m;
    }
}
