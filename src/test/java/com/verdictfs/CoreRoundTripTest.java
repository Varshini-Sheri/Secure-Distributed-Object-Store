package com.verdictfs;

import com.verdictfs.core.GF;
import com.verdictfs.protocol.AvidFp;
import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;
import com.verdictfs.core.ReedSolomon;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the core/protocol layers: GF field ops, systematic
 * encoding, FPCC verification for both systematic and parity fragments, and
 * decode from an arbitrary m-subset.
 */
class CoreRoundTripTest {

    @Test
    void gfFieldSanity() {
        assertEquals(1, GF.mul(0x53, 0xCA));
        assertEquals(202, GF.inv(0x53));
        assertEquals(0x53, GF.inv(GF.inv(0x53)));
        assertEquals(114, GF.pow(3, 10));
    }

    @Test
    void generatorIsSystematic() {
        int[][] g = ReedSolomon.getGenerator(5, 3);
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                assertEquals(i == j ? 1 : 0, g[i][j], "systematic rows must be identity");
            }
        }
    }

    @Test
    void everyFragmentVerifiesAgainstFpcc() {
        int n = 5, m = 3;
        byte[] data = "AVID-FP unit test payload with some length.".getBytes(StandardCharsets.UTF_8);
        List<byte[]> frags = AvidFp.encodeFragment(data, n, m);
        FPCC fpcc = AvidFp.buildFpcc(frags, n, m);
        for (int i = 0; i < n; i++) {
            Fragment fr = new Fragment(i, frags.get(i), data.length);
            assertTrue(AvidFp.verifyFragment(fr, fpcc, i, n, m),
                    "fragment " + i + " should verify");
        }
    }

    @Test
    void corruptFragmentFailsVerification() {
        int n = 5, m = 3;
        byte[] data = "corrupt me".getBytes(StandardCharsets.UTF_8);
        List<byte[]> frags = AvidFp.encodeFragment(data, n, m);
        FPCC fpcc = AvidFp.buildFpcc(frags, n, m);

        byte[] bad = frags.get(0).clone();
        bad[0] ^= 0xFF;
        assertFalse(AvidFp.verifyFragment(new Fragment(0, bad, data.length), fpcc, 0, n, m),
                "a corrupted fragment must fail FPCC verification");
    }

    @Test
    void decodeFromParitySubset() {
        int n = 5, m = 3;
        byte[] data = "reconstruct from a parity-containing subset".getBytes(StandardCharsets.UTF_8);
        List<byte[]> frags = AvidFp.encodeFragment(data, n, m);

        // Use fragments {1, 3, 4} — includes two parity fragments.
        List<ReedSolomon.Frag> subset = new ArrayList<>();
        subset.add(new ReedSolomon.Frag(1, frags.get(1)));
        subset.add(new ReedSolomon.Frag(3, frags.get(3)));
        subset.add(new ReedSolomon.Frag(4, frags.get(4)));

        byte[] recovered = AvidFp.decodeFragments(subset, n, m, data.length);
        assertArrayEquals(data, recovered);
    }
}
