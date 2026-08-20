package com.verdictfs.protocol;

import com.verdictfs.core.Fingerprint;
import com.verdictfs.core.ReedSolomon;
import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * AVID-FP protocol logic: FPCC construction, seed derivation, fragment
 * verification (Definition 3.3, Hendricks et al. PODC 2007), and erasure
 * coding entry points. Ports core/fpcc.py and protocol/avid_fp.py.
 */
public final class AvidFp {

    private AvidFp() {}

    // ------------------------------------------------------------------
    // Erasure coding
    // ------------------------------------------------------------------

    /** Encode data into n fragments; any m suffice for reconstruction. */
    public static List<byte[]> encodeFragment(byte[] data, int n, int m) {
        byte[][] frags = ReedSolomon.encode(data, n, m);
        List<byte[]> out = new ArrayList<>(n);
        for (byte[] f : frags) {
            out.add(f);
        }
        return out;
    }

    /** Reconstruct original data from any m of n (index, data) pairs. */
    public static byte[] decodeFragments(List<ReedSolomon.Frag> fragments, int n, int m, int originalLen) {
        return ReedSolomon.decode(fragments, n, m, originalLen);
    }

    // ------------------------------------------------------------------
    // FPCC construction (client, before dispersal)
    // ------------------------------------------------------------------

    /**
     * Build an FPCC from n already-encoded fragments.
     *   cc[i] = SHA-256(fragment_i)                  for i in [0, n)
     *   seed  = SHA-256(cc[0] || ... || cc[n-1])
     *   fp[i] = fingerprintFromSeed(seed, fragment_i) for i in [0, m)
     */
    public static FPCC buildFpcc(List<byte[]> fragments, int n, int m) {
        if (fragments.size() != n) {
            throw new IllegalArgumentException("Expected " + n + " fragments, got " + fragments.size());
        }
        if (m > n) {
            throw new IllegalArgumentException("m must be <= n");
        }

        List<byte[]> cc = new ArrayList<>(n);
        for (byte[] f : fragments) {
            cc.add(Fingerprint.sha256().digest(f));
        }

        byte[] seed = deriveSeed(cc);

        List<byte[]> fp = new ArrayList<>(m);
        for (int i = 0; i < m; i++) {
            fp.add(Fingerprint.fingerprintFromSeed(seed, fragments.get(i)));
        }

        return new FPCC(cc, fp);
    }

    /** Recompute the random-oracle seed from a list of fragment hashes. */
    public static byte[] deriveSeed(List<byte[]> cc) {
        MessageDigest h = Fingerprint.sha256();
        for (byte[] c : cc) {
            h.update(c);
        }
        return h.digest();
    }

    // ------------------------------------------------------------------
    // Expected fingerprint for a given fragment index
    // ------------------------------------------------------------------

    /**
     * Expected FINGERPRINT_LEN-byte fingerprint for fragment at index i.
     * For i < m (systematic): fp[i] directly.
     * For i >= m (parity):    RS-encode fp[0..m-1] to derive fp[i].
     */
    public static byte[] expectedFingerprint(FPCC fpcc, int fragmentIndex, int n, int m) {
        if (fragmentIndex < m) {
            return fpcc.fp.get(fragmentIndex);
        }
        return ReedSolomon.encodeFingerprintsAt(fpcc.fp, fragmentIndex, n, m);
    }

    // ------------------------------------------------------------------
    // Verification (server on /disperse; client on /retrieve)
    // ------------------------------------------------------------------

    /**
     * Verify that fragment is consistent with fpcc (Definition 3.3).
     *   (a) SHA-256(fragment.data) == fpcc.cc[fragment.index]
     *   (b) fingerprintFromSeed(seed, data) == expectedFingerprint(fpcc, i, n, m)
     */
    public static boolean verifyFragment(Fragment fragment, FPCC fpcc, int serverId, int n, int m) {
        int i = fragment.index;
        byte[] data = fragment.data;

        // Check (a) - collision-resistant hash
        byte[] hash = Fingerprint.sha256().digest(data);
        if (!Arrays.equals(hash, fpcc.cc.get(i))) {
            return false;
        }

        // Check (b) - homomorphic fingerprint
        byte[] seed = deriveSeed(fpcc.cc);
        byte[] actualFp = Fingerprint.fingerprintFromSeed(seed, data);
        byte[] expectedFp = expectedFingerprint(fpcc, i, n, m);

        return Arrays.equals(actualFp, expectedFp);
    }

    // ------------------------------------------------------------------
    // FPCC digest for echo/ready messages
    // ------------------------------------------------------------------

    /**
     * Short digest of the FPCC for echo/ready messages.
     * SHA-256(cc[0] || ... || fp[0] || ...). Both partners must use this.
     */
    public static byte[] computeFpccDigest(FPCC fpcc) {
        MessageDigest h = Fingerprint.sha256();
        for (byte[] c : fpcc.cc) {
            h.update(c);
        }
        for (byte[] f : fpcc.fp) {
            h.update(f);
        }
        return h.digest();
    }
}
