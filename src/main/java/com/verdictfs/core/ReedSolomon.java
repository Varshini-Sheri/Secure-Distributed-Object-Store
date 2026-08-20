package com.verdictfs.core;

import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;

/**
 * Systematic (m, n) Reed-Solomon erasure code over GF(2^8).
 *
 * Direct port of core/rs.py. Both encode() and fingerprint verification use
 * this same generator matrix, so the homomorphic linearity property holds:
 *   fp(s, encode_i(data)) == encode_i(fp(s, data[0..m-1]))
 *
 * Systematic Vandermonde construction: G[i] = V[i] . V_top^{-1}, where
 * V[i] = [alpha_i^0, ..., alpha_i^(m-1)] and alpha_i = i+1. The first m rows
 * of G form the identity (systematic property).
 */
public final class ReedSolomon {

    private ReedSolomon() {}

    private static final Map<Long, int[][]> GENERATOR_CACHE = new HashMap<>();

    private static long cacheKey(int n, int m) {
        return (((long) n) << 32) | (m & 0xffffffffL);
    }

    /** Row of Vandermonde matrix: [alpha^0, alpha^1, ..., alpha^(m-1)]. */
    private static int[] vandermondeRow(int alpha, int m) {
        int[] row = new int[m];
        for (int j = 0; j < m; j++) {
            row[j] = GF.pow(alpha, j);
        }
        return row;
    }

    /** Dot product of a GF row and a GF vector. */
    private static int matMulRowVec(int[] row, int[] vec) {
        int result = 0;
        int len = Math.min(row.length, vec.length);
        for (int i = 0; i < len; i++) {
            result = GF.add(result, GF.mul(row[i], vec[i]));
        }
        return result;
    }

    /** Gaussian elimination to invert an n x n GF(2^8) matrix. */
    static int[][] matrixInverse(int[][] matrix, int n) {
        // Augment with identity: aug[i] = matrix[i] ++ e_i
        int[][] aug = new int[n][2 * n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(matrix[i], 0, aug[i], 0, n);
            aug[i][n + i] = 1;
        }

        for (int col = 0; col < n; col++) {
            int pivot = -1;
            for (int row = col; row < n; row++) {
                if (aug[row][col] != 0) {
                    pivot = row;
                    break;
                }
            }
            if (pivot < 0) {
                throw new IllegalArgumentException("Matrix is singular (column " + col + ")");
            }
            int[] tmp = aug[col];
            aug[col] = aug[pivot];
            aug[pivot] = tmp;

            int scale = GF.inv(aug[col][col]);
            for (int k = 0; k < 2 * n; k++) {
                aug[col][k] = GF.mul(aug[col][k], scale);
            }

            for (int row = 0; row < n; row++) {
                if (row != col && aug[row][col] != 0) {
                    int factor = aug[row][col];
                    for (int k = 0; k < 2 * n; k++) {
                        aug[row][k] = GF.add(aug[row][k], GF.mul(factor, aug[col][k]));
                    }
                }
            }
        }

        int[][] result = new int[n][n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(aug[i], n, result[i], 0, n);
        }
        return result;
    }

    private static int[][] makeSystematicGenerator(int n, int m) {
        int[][] v = new int[n][];
        for (int i = 0; i < n; i++) {
            v[i] = vandermondeRow(i + 1, m);
        }

        int[][] vTop = new int[m][m];
        for (int i = 0; i < m; i++) {
            System.arraycopy(v[i], 0, vTop[i], 0, m);
        }
        int[][] invTop = matrixInverse(vTop, m);

        // G[i][c] = v[i] . invTop[:, c]  =  sum_r v[i][r] * invTop[r][c]
        int[][] g = new int[n][m];
        for (int i = 0; i < n; i++) {
            for (int c = 0; c < m; c++) {
                int[] col = new int[m];
                for (int r = 0; r < m; r++) {
                    col[r] = invTop[r][c];
                }
                g[i][c] = matMulRowVec(v[i], col);
            }
        }
        return g;
    }

    public static synchronized int[][] getGenerator(int n, int m) {
        long key = cacheKey(n, m);
        return GENERATOR_CACHE.computeIfAbsent(key, k -> makeSystematicGenerator(n, m));
    }

    /**
     * Encode data into n fragments, m of which suffice for reconstruction.
     * data is zero-padded to a multiple of m. Returns n equal-length byte arrays.
     */
    public static byte[][] encode(byte[] data, int n, int m) {
        int padLen = Math.floorMod(-data.length, m);
        int paddedLen = data.length + padLen;
        int chunkSize = paddedLen / m;

        // Split into m equal input chunks (zero-padded tail)
        int[][] inputChunks = new int[m][chunkSize];
        for (int j = 0; j < m; j++) {
            for (int b = 0; b < chunkSize; b++) {
                int idx = j * chunkSize + b;
                inputChunks[j][b] = (idx < data.length) ? (data[idx] & 0xFF) : 0;
            }
        }

        int[][] g = getGenerator(n, m);

        byte[][] output = new byte[n][chunkSize];
        for (int i = 0; i < n; i++) {
            for (int bytePos = 0; bytePos < chunkSize; bytePos++) {
                int val = 0;
                for (int j = 0; j < m; j++) {
                    val = GF.add(val, GF.mul(g[i][j], inputChunks[j][bytePos]));
                }
                output[i][bytePos] = (byte) val;
            }
        }
        return output;
    }

    /** (index, data) fragment pair for decoding. */
    public static final class Frag {
        public final int index;
        public final byte[] data;
        public Frag(int index, byte[] data) {
            this.index = index;
            this.data = data;
        }
    }

    /**
     * Reconstruct data from any m of n (index, data) pairs.
     * If originalLen >= 0, strips zero-padding to that length.
     */
    public static byte[] decode(List<Frag> fragments, int n, int m, int originalLen) {
        if (fragments.size() < m) {
            throw new IllegalArgumentException("Need at least m fragments to decode");
        }
        List<Frag> use = fragments.subList(0, m);
        int chunkSize = use.get(0).data.length;

        int[] indices = new int[m];
        int[][] chunks = new int[m][chunkSize];
        for (int k = 0; k < m; k++) {
            indices[k] = use.get(k).index;
            byte[] d = use.get(k).data;
            for (int b = 0; b < chunkSize; b++) {
                chunks[k][b] = d[b] & 0xFF;
            }
        }

        int[][] g = getGenerator(n, m);
        int[][] gSub = new int[m][m];
        for (int k = 0; k < m; k++) {
            System.arraycopy(g[indices[k]], 0, gSub[k], 0, m);
        }
        int[][] gSubInv = matrixInverse(gSub, m);

        byte[] out = new byte[m * chunkSize];
        for (int j = 0; j < m; j++) {
            for (int bytePos = 0; bytePos < chunkSize; bytePos++) {
                int val = 0;
                for (int k = 0; k < m; k++) {
                    val = GF.add(val, GF.mul(gSubInv[j][k], chunks[k][bytePos]));
                }
                out[j * chunkSize + bytePos] = (byte) val;
            }
        }

        if (originalLen >= 0 && originalLen <= out.length) {
            byte[] trimmed = new byte[originalLen];
            System.arraycopy(out, 0, trimmed, 0, originalLen);
            return trimmed;
        }
        return out;
    }

    /**
     * Given m fingerprints (each fpLen bytes), return the fingerprint that
     * server targetIndex should have, using the same generator matrix as
     * encode() so the homomorphic property holds.
     */
    public static byte[] encodeFingerprintsAt(List<byte[]> fpList, int targetIndex, int n, int m) {
        int[][] g = getGenerator(n, m);
        int[] row = g[targetIndex];
        int fpLen = fpList.get(0).length;
        byte[] result = new byte[fpLen];
        for (int bytePos = 0; bytePos < fpLen; bytePos++) {
            int val = 0;
            for (int j = 0; j < m; j++) {
                val = GF.add(val, GF.mul(row[j], fpList.get(j)[bytePos] & 0xFF));
            }
            result[bytePos] = (byte) val;
        }
        return result;
    }
}
