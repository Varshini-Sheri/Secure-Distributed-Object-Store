package com.verdictfs.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Homomorphic evaluation fingerprinting over GF(2^8).
 * Direct port of core/fingerprint.py.
 *
 * fp(s, D) = D[0] + D[1]*s + D[2]*s^2 + ... (Horner, in GF(2^8)) = one byte.
 * For FINGERPRINT_LEN bytes of security we evaluate at FINGERPRINT_LEN
 * independent points derived from a seed via SHA-256 + rejection sampling.
 *
 * Homomorphic property (per position): fp_j(D1 ^ D2) = fp_j(D1) ^ fp_j(D2),
 * so fingerprints of erasure-coded fragments are themselves coded the same way.
 */
public final class Fingerprint {
    public static final int FINGERPRINT_LEN = 16;   // 128-bit fingerprint

    private Fingerprint() {}

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Derive `count` distinct GF(2^8) evaluation points from a seed.
     * SHA-256 expansion + rejection sampling. Maps each byte to [2, 255]
     * (val = byte % 254 + 2) to avoid trivial points 0 and 1. Every node must
     * derive the same points from the same seed, so this logic must stay
     * deterministic and unchanged.
     */
    static int[] deriveEvalPoints(byte[] seed, int count) {
        List<Integer> points = new ArrayList<>(count);
        Set<Integer> seen = new HashSet<>();
        int counter = 0;
        while (points.size() < count) {
            MessageDigest md = sha256();
            md.update(seed);
            md.update(intToBytesBig(counter));
            byte[] h = md.digest();
            for (byte b : h) {
                int val = (b & 0xFF) % 254 + 2;
                if (!seen.contains(val)) {
                    seen.add(val);
                    points.add(val);
                    if (points.size() == count) {
                        break;
                    }
                }
            }
            counter++;
        }
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = points.get(i);
        }
        return out;
    }

    private static byte[] intToBytesBig(int v) {
        return new byte[] {
            (byte) ((v >>> 24) & 0xFF),
            (byte) ((v >>> 16) & 0xFF),
            (byte) ((v >>> 8) & 0xFF),
            (byte) (v & 0xFF)
        };
    }

    /** Evaluate the polynomial with coefficients=data at point s. Returns [0,255]. */
    public static int fingerprint(int s, byte[] data) {
        int[] poly = new int[data.length];
        for (int i = 0; i < data.length; i++) {
            poly[i] = data[i] & 0xFF;
        }
        return GF.eval(poly, s);
    }

    /** Compute fingerprints at each point. Returns FINGERPRINT_LEN bytes. */
    public static byte[] multiFingerprint(int[] evalPoints, byte[] data) {
        byte[] out = new byte[evalPoints.length];
        for (int i = 0; i < evalPoints.length; i++) {
            out[i] = (byte) fingerprint(evalPoints[i], data);
        }
        return out;
    }

    /** Derive eval points from seed, return FINGERPRINT_LEN-byte fingerprint. */
    public static byte[] fingerprintFromSeed(byte[] seed, byte[] data) {
        int[] evalPoints = deriveEvalPoints(seed, FINGERPRINT_LEN);
        return multiFingerprint(evalPoints, data);
    }
}
