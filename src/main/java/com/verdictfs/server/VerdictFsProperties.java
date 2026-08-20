package com.verdictfs.server;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Node configuration, bound from properties prefixed "verdictfs".
 *
 * Maps to environment variables via Spring's relaxed binding, e.g.
 *   VERDICTFS_SERVER_ID, VERDICTFS_N, VERDICTFS_M, VERDICTFS_F,
 *   VERDICTFS_SERVER_URLS, VERDICTFS_DATA_DIR
 *
 * server-urls is the full comma-separated list of all node base URLs, including
 * this node's own URL at position serverId.
 */
@ConfigurationProperties(prefix = "verdictfs")
public class VerdictFsProperties {

    /** 0-based index of this node. */
    private int serverId = 0;

    /** Total number of servers. */
    private int n = 5;

    /** Reconstruction threshold (erasure-code k). */
    private int m = 3;

    /** Maximum tolerated Byzantine faults. */
    private int f = 1;

    /** All node base URLs, including self, in server-id order. */
    private List<String> serverUrls = new ArrayList<>();

    /** Directory for fragment persistence. */
    private String dataDir = "./data";

    /** Connect timeout (seconds) for server-to-server HTTP calls. Bump this
     *  up for real network deployments (e.g. across EC2 instances/regions),
     *  where latency is higher and less predictable than on localhost. */
    private int peerConnectTimeoutSeconds = 5;

    /** Read timeout (seconds) for server-to-server HTTP calls. */
    private int peerReadTimeoutSeconds = 10;

    public int getServerId() { return serverId; }
    public void setServerId(int serverId) { this.serverId = serverId; }

    public int getN() { return n; }
    public void setN(int n) { this.n = n; }

    public int getM() { return m; }
    public void setM(int m) { this.m = m; }

    public int getF() { return f; }
    public void setF(int f) { this.f = f; }

    public List<String> getServerUrls() { return serverUrls; }
    public void setServerUrls(List<String> serverUrls) { this.serverUrls = serverUrls; }

    public String getDataDir() { return dataDir; }
    public void setDataDir(String dataDir) { this.dataDir = dataDir; }

    public int getPeerConnectTimeoutSeconds() { return peerConnectTimeoutSeconds; }
    public void setPeerConnectTimeoutSeconds(int peerConnectTimeoutSeconds) {
        this.peerConnectTimeoutSeconds = peerConnectTimeoutSeconds;
    }

    public int getPeerReadTimeoutSeconds() { return peerReadTimeoutSeconds; }
    public void setPeerReadTimeoutSeconds(int peerReadTimeoutSeconds) {
        this.peerReadTimeoutSeconds = peerReadTimeoutSeconds;
    }

    /** Self URL for this node. */
    public String selfUrl() {
        return serverUrls.get(serverId);
    }

    /** All peer URLs (everyone except self). */
    public List<String> peers() {
        String self = selfUrl();
        List<String> peers = new ArrayList<>();
        for (String u : serverUrls) {
            if (!u.equals(self)) {
                peers.add(u);
            }
        }
        return peers;
    }
}
