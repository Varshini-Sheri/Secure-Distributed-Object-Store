package com.verdictfs.core;

/**
 * GF(2^8) finite field arithmetic.
 * Irreducible polynomial: x^8 + x^4 + x^3 + x + 1 (0x11B, AES polynomial).
 * Generator: 0x03 (= x+1), order 255 under 0x11B.
 *
 * The polynomial and generator are fixed: every node must use the same field
 * arithmetic, or the homomorphic fingerprint property breaks.
 *
 * All inputs/outputs are ints in [0, 255].
 */
public final class GF {
    private static final int MODULUS = 0x11B;   // x^8 + x^4 + x^3 + x + 1
    private static final int GENERATOR = 0x03;  // x + 1

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x = mulRaw(x, GENERATOR);   // x = GENERATOR^(i+1)
        }
        for (int i = 255; i < 512; i++) {
            EXP[i] = EXP[i - 255];
        }
    }

    private GF() {}

    /** Bitwise GF(2^8) multiply - O(8). Used only to build tables. */
    private static int mulRaw(int a, int b) {
        int result = 0;
        while (b != 0) {
            if ((b & 1) != 0) {
                result ^= a;
            }
            b >>= 1;
            a = ((a & 0x80) != 0) ? ((a << 1) ^ MODULUS) : (a << 1);
        }
        return result & 0xFF;
    }

    public static int add(int a, int b) {
        return a ^ b;
    }

    public static int sub(int a, int b) {
        return a ^ b;
    }

    public static int mul(int a, int b) {
        if (a == 0 || b == 0) {
            return 0;
        }
        return EXP[LOG[a] + LOG[b]];
    }

    public static int inv(int a) {
        if (a == 0) {
            throw new ArithmeticException("0 has no inverse in GF(2^8)");
        }
        return EXP[255 - LOG[a]];
    }

    public static int div(int a, int b) {
        return mul(a, inv(b));
    }

    public static int pow(int a, int n) {
        if (n == 0) {
            return 1;
        }
        if (a == 0) {
            return 0;
        }
        return EXP[(LOG[a] * n) % 255];
    }

    /**
     * Evaluate polynomial at point s via Horner's rule.
     * poly[0] is the constant term: poly[0] + poly[1]*s + poly[2]*s^2 + ...
     */
    public static int eval(int[] poly, int s) {
        int result = 0;
        for (int i = poly.length - 1; i >= 0; i--) {
            result = add(mul(result, s), poly[i]);
        }
        return result;
    }
}
