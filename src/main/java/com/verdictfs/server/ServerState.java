package com.verdictfs.server;

import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Global + per-key protocol state for one server node. A per-key
 * ReentrantLock guards each key's state; NodeController holds it around
 * each protocol transition (disperse / echo / ready / store).
 *
 * Thresholds (f = max faulty):
 *   echoThreshold  = n - f    (echoes needed before sending READY)
 *   readyThreshold = f + 1    (readys needed to amplify READY)
 *   storeThreshold = 2f + 1   (readys needed to commit)
 */
public final class ServerState {

    /** All state a server tracks for a single object key. */
    public static final class KeyState {
        public Fragment fragment;
        public FPCC fpcc;
        public byte[] fpccDigest;

        public boolean verified;
        public boolean echoed;
        public boolean readySent;
        public boolean stored;

        public final Set<Integer> echoSet = new HashSet<>();
        public final Set<Integer> readySet = new HashSet<>();

        public final ReentrantLock lock = new ReentrantLock();
    }

    public final int serverId;
    public final int n;
    public final int m;
    public final int f;

    final Map<String, KeyState> keys = new ConcurrentHashMap<>();

    public ServerState(int serverId, int n, int m, int f) {
        this.serverId = serverId;
        this.n = n;
        this.m = m;
        this.f = f;
    }

    public KeyState getOrCreate(String key) {
        return keys.computeIfAbsent(key, k -> new KeyState());
    }

    public KeyState get(String key) {
        return keys.get(key);
    }

    public void remove(String key) {
        keys.remove(key);
    }

    public int echoThreshold()  { return n - f; }
    public int readyThreshold() { return f + 1; }
    public int storeThreshold() { return 2 * f + 1; }
}
