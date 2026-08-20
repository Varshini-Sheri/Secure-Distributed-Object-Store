package com.verdictfs.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fire-and-forget broadcast of echo/ready messages to peer nodes.
 *
 * Each broadcast fans out to the other 4 nodes on a background thread and
 * doesn't wait for a reply: Byzantine fault tolerance means some peers are
 * expected to be slow or unreachable, and the protocol's echo/ready
 * thresholds already account for that, so a failed POST is just logged.
 */
@Component
public class PeerBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(PeerBroadcaster.class);

    private final RestClient restClient;
    private final List<String> peers;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public PeerBroadcaster(RestClient peerRestClient, VerdictFsProperties props) {
        this.restClient = peerRestClient;
        this.peers = props.peers();
    }

    /** POST the given body to `path` on every peer, asynchronously. */
    public void broadcast(String path, Object body) {
        for (String peer : peers) {
            executor.submit(() -> {
                try {
                    restClient.post().uri(peer + path).body(body).retrieve().toBodilessEntity();
                } catch (Exception e) {
                    log.warn("broadcast to {}{} failed: {}", peer, path, e.getMessage());
                }
            });
        }
    }
}
