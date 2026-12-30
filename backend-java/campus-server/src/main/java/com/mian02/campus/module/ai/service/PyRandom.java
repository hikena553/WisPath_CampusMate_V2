package com.mian02.campus.module.ai.service;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * 与 Python {@code random.Random(seed_string)} 完全一致的 MT19937 实现。
 *
 * Python 的运势抽取使用 {@code random.Random(f"{user.id}-{today}")} + seq[randbelow(len)]，
 * 若用 java.util.Random 会导致 keyword / lucky_color / lucky_time 与 Python 不一致，
 * 对拍时难以区分「确定性字段」。本类复刻 CPython 的 seed(version=2) + init_by_array +
 * getrandbits + _randbelow_with_getrandbits 语义。
 */
public final class PyRandom {

    private static final int N = 624;
    private static final int M = 397;
    private static final int[] MAG01 = {0, 0x9908b0df};
    private final int[] mt = new int[N];
    private int mti = N + 1;

    public PyRandom(String seed) {
        seedString(seed);
    }

    private void seedString(String seed) {
        try {
            byte[] s = seed.getBytes(StandardCharsets.UTF_8);
            MessageDigest sha = MessageDigest.getInstance("SHA-512");
            byte[] h = sha.digest(s);
            byte[] combined = new byte[s.length + h.length];
            System.arraycopy(s, 0, combined, 0, s.length);
            System.arraycopy(h, 0, combined, s.length, h.length);
            BigInteger a = new BigInteger(1, combined);
            int bits = a.bitLength();
            int n = bits == 0 ? 0 : (bits - 1) / 32 + 1;
            int[] key = new int[n];
            BigInteger mask = BigInteger.valueOf(0xffffffffL);
            for (int i = 0; i < n; i++) {
                key[i] = a.and(mask).intValue();
                a = a.shiftRight(32);
            }
            initByArray(key);
        } catch (Exception e) {
            throw new IllegalStateException("seed init failed", e);
        }
    }

    private void initGenrand(long seed) {
        mt[0] = (int) seed;
        for (mti = 1; mti < N; mti++) {
            long prev = mt[mti - 1] & 0xffffffffL;
            mt[mti] = (int) (1812433253L * (prev ^ (prev >>> 30)) + mti);
        }
    }

    private void initByArray(int[] key) {
        initGenrand(19650218L);
        int i = 1;
        int j = 0;
        int k = Math.max(N, key.length);
        for (; k > 0; k--) {
            long prev = mt[i - 1] & 0xffffffffL;
            long v = (mt[i] & 0xffffffffL);
            v = (v ^ ((prev ^ (prev >>> 30)) * 1664525L)) & 0xffffffffL;
            v = (v + (key[j] & 0xffffffffL) + j) & 0xffffffffL;
            mt[i] = (int) v;
            i++;
            j++;
            if (i >= N) {
                mt[0] = mt[N - 1];
                i = 1;
            }
            if (j >= key.length) {
                j = 0;
            }
        }
        for (k = N - 1; k > 0; k--) {
            long prev = mt[i - 1] & 0xffffffffL;
            long v = (mt[i] & 0xffffffffL);
            v = (v ^ ((prev ^ (prev >>> 30)) * 1566083941L)) & 0xffffffffL;
            v = (v - i) & 0xffffffffL;
            mt[i] = (int) v;
            i++;
            if (i >= N) {
                mt[0] = mt[N - 1];
                i = 1;
            }
        }
        mt[0] = 0x80000000;
    }

    private int genrandInt32() {
        int y;
        if (mti >= N) {
            int kk;
            if (mti == N + 1) {
                initGenrand(5489L);
            }
            for (kk = 0; kk < N - M; kk++) {
                y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff);
                mt[kk] = mt[kk + M] ^ (y >>> 1) ^ MAG01[y & 1];
            }
            for (; kk < N - 1; kk++) {
                y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff);
                mt[kk] = mt[kk + (M - N)] ^ (y >>> 1) ^ MAG01[y & 1];
            }
            y = (mt[N - 1] & 0x80000000) | (mt[0] & 0x7fffffff);
            mt[N - 1] = mt[M - 1] ^ (y >>> 1) ^ MAG01[y & 1];
            mti = 0;
        }
        y = mt[mti++];
        y ^= (y >>> 11);
        y ^= (y << 7) & 0x9d2c5680;
        y ^= (y << 15) & 0xefc60000;
        y ^= (y >>> 18);
        return y;
    }

    /** k <= 32 的 getrandbits（choice 所需 n 都小于 2^32）。 */
    private long getrandbits(int k) {
        if (k == 0) {
            return 0;
        }
        if (k <= 32) {
            return (genrandInt32() & 0xffffffffL) >>> (32 - k);
        }
        long result = 0;
        int shift = 0;
        long r = genrandInt32() & 0xffffffffL;
        int words = (k - 1) / 32 + 1;
        for (int i = 0; i < words; i++) {
            if (i > 0) {
                r = genrandInt32() & 0xffffffffL;
            }
            result |= r << shift;
            shift += 32;
            if (shift >= k) {
                break;
            }
        }
        return result & ((1L << k) - 1);
    }

    private int randBelow(int n) {
        int k = 32 - Integer.numberOfLeadingZeros(n);
        long r = getrandbits(k);
        while (r >= n) {
            r = getrandbits(k);
        }
        return (int) r;
    }

    public <T> T choice(List<T> seq) {
        return seq.get(randBelow(seq.size()));
    }
}
