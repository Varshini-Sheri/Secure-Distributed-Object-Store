package com.verdictfs.client;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Command-line client for VerdictFS.
 *
 *   put <filepath> [key]     disperse a file
 *   get <key> <output>       retrieve and reassemble
 *   status <key>             per-server AVID-FP status
 *
 * Configuration via env vars: SERVER_URLS (comma-separated), N, M.
 *
 * This is a thin main() rather than a Spring @Component: the client is a
 * short-lived process that shouldn't boot an embedded web server, so it just
 * constructs a RestClient and drives VerdictFsClient. A single object is
 * stored under the chunk key "<key>/chunk/0" - a fixed convention, not a
 * general chunker, since files are stored whole in this simplified version.
 */
public final class Cli {

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            usage();
            System.exit(1);
        }

        List<String> urls = new ArrayList<>();
        String urlsEnv = System.getenv().getOrDefault("SERVER_URLS",
                "http://localhost:5000,http://localhost:5001,http://localhost:5002,"
              + "http://localhost:5003,http://localhost:5004");
        for (String u : urlsEnv.split(",")) urls.add(u.trim());
        int n = Integer.parseInt(System.getenv().getOrDefault("N", String.valueOf(urls.size())));
        int m = Integer.parseInt(System.getenv().getOrDefault("M", "3"));

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(20));
        RestClient restClient = RestClient.builder().requestFactory(factory).build();

        VerdictFsClient client = new VerdictFsClient(urls, n, m, restClient);

        switch (args[0]) {
            case "put":    doPut(client, args); break;
            case "get":    doGet(client, args); break;
            case "status": doStatus(client, args); break;
            default:
                usage();
                System.exit(1);
        }
    }

    private static void doPut(VerdictFsClient client, String[] args) throws Exception {
        if (args.length < 2) { System.err.println("put <filepath> [key]"); System.exit(1); }
        Path file = Paths.get(args[1]);
        if (!Files.exists(file)) { System.err.println("File not found: " + file); System.exit(1); }
        String key = (args.length >= 3) ? args[2] : file.getFileName().toString();
        byte[] data = Files.readAllBytes(file);
        String chunkKey = key + "/chunk/0";

        System.out.printf("VerdictFS put  %s -> %s  (%d bytes)%n", file, key, data.length);
        client.put(chunkKey, data);

        try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
        List<Map<String, Object>> statuses = client.status(chunkKey);
        int stored = 0;
        System.out.println("server | verified | echoes | readys | stored");
        for (Map<String, Object> s : statuses) {
            boolean st = Boolean.TRUE.equals(s.get("stored"));
            if (st) stored++;
            System.out.printf("  %s    |    %s     |   %s    |   %s    | %s%n",
                    s.get("server"),
                    Boolean.TRUE.equals(s.get("verified")) ? "Y" : "N",
                    s.get("echo_count"), s.get("ready_count"),
                    st ? "stored" : "pending");
        }
        if (stored >= client.m()) {
            System.out.printf("%nStored on %d/%d servers (need any %d to reconstruct)%n",
                    stored, client.serverCount(), client.m());
        } else {
            System.out.printf("%nOnly stored on %d/%d servers%n", stored, client.serverCount());
        }
    }

    private static void doGet(VerdictFsClient client, String[] args) throws Exception {
        if (args.length < 3) { System.err.println("get <key> <output>"); System.exit(1); }
        String key = args[1];
        Path output = Paths.get(args[2]);
        String chunkKey = key.contains("/chunk/") ? key : key + "/chunk/0";

        System.out.printf("VerdictFS get  key=%s -> %s%n", key, output);
        VerdictFsClient.GetResult result;
        try {
            result = client.get(chunkKey);
        } catch (RuntimeException e) {
            System.err.println("Retrieval failed: " + e.getMessage());
            System.exit(1);
            return;
        }

        System.out.println("server | reachable | has_frag | fpcc_verified | used");
        result.serverResults.sort((a, b) -> Integer.compare(a.server, b.server));
        for (VerdictFsClient.ServerRetrieveResult s : result.serverResults) {
            String fpccCol = s.fpccVerified ? "pass"
                    : (s.hadFragment ? "FAIL-lying" : "-");
            System.out.printf("  %d    |    %s     |    %s    |    %-10s |  %s%n",
                    s.server,
                    s.reachable ? "Y" : "offline",
                    s.hadFragment ? "Y" : "N",
                    fpccCol,
                    s.used ? "Y" : "-");
        }

        Files.write(output, result.data);
        System.out.printf("%nWrote %d bytes -> %s%n", result.data.length, output);
    }

    private static void doStatus(VerdictFsClient client, String[] args) {
        if (args.length < 2) { System.err.println("status <key>"); System.exit(1); }
        String key = args[1];
        String chunkKey = key.contains("/chunk/") ? key : key + "/chunk/0";
        List<Map<String, Object>> statuses = client.status(chunkKey);
        System.out.println("server | verified | echoes | readys | stored");
        for (Map<String, Object> s : statuses) {
            System.out.printf("  %s    |    %s     |   %s    |   %s    | %s%n",
                    s.get("server"),
                    Boolean.TRUE.equals(s.get("verified")) ? "Y" : "N",
                    s.get("echo_count"), s.get("ready_count"),
                    Boolean.TRUE.equals(s.get("stored")) ? "stored" : "pending");
        }
    }

    private static void usage() {
        System.err.println("Usage:");
        System.err.println("  put <filepath> [key]");
        System.err.println("  get <key> <output>");
        System.err.println("  status <key>");
    }
}
