package com.verdictfs.protocol;

import java.util.List;

/**
 * Core wire data structures for VerdictFS, ported from protocol/messages.py.
 * Byte fields are base64-encoded when (de)serialized to JSON; that encoding
 * lives in the server/client HTTP layer, not here.
 */
public final class Messages {

    private Messages() {}

    /**
     * Fingerprinted Cross-Checksum.
     * cc[i] = SHA-256(fragment_i)          for i in [0, n)
     * fp[i] = fingerprint(seed, fragment_i) for i in [0, m)
     */
    public static final class FPCC {
        public final List<byte[]> cc;   // len == n
        public final List<byte[]> fp;   // len == m

        public FPCC(List<byte[]> cc, List<byte[]> fp) {
            this.cc = cc;
            this.fp = fp;
        }
    }

    /** A single erasure-coded fragment assigned to one server. */
    public static final class Fragment {
        public final int index;
        public final byte[] data;
        public final int originalLen;   // chunk length before RS zero-padding

        public Fragment(int index, byte[] data, int originalLen) {
            this.index = index;
            this.data = data;
            this.originalLen = originalLen;
        }
    }
}
