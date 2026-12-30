package com.mian02.campus.infra.crypto;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * 青果教务系统（KINGOSOFT）登录参数 DES 加密（对应 Python app/services/kingo_des.py）。
 * 与青果前端 jkingo.des 逐函数对齐：数据按 4 字符分块，每块 64 bit 位数组做标准 DES 迭代加密，
 * 输出大写 hex 再 base64 编码。
 */
public final class KingoDes {

    private KingoDes() {
    }

    private static final int[] KEY_LOOP = {1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1};

    private static final int[] P_SOURCE = {
            15, 6, 19, 20, 28, 11, 27, 16, 0, 14, 22, 25, 4, 17, 30, 9,
            1, 7, 23, 13, 31, 26, 2, 8, 18, 12, 29, 5, 21, 10, 3, 24};

    private static final int[] FP_SOURCE = {
            39, 7, 47, 15, 55, 23, 63, 31,
            38, 6, 46, 14, 54, 22, 62, 30,
            37, 5, 45, 13, 53, 21, 61, 29,
            36, 4, 44, 12, 52, 20, 60, 28,
            35, 3, 43, 11, 51, 19, 59, 27,
            34, 2, 42, 10, 50, 18, 58, 26,
            33, 1, 41, 9, 49, 17, 57, 25,
            32, 0, 40, 8, 48, 16, 56, 24};

    private static final int[] PC2 = {
            13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3,
            25, 7, 15, 6, 26, 19, 12, 1, 40, 51, 30, 36, 46, 54, 29, 39,
            50, 44, 32, 47, 43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31};

    private static final int[][][] SBOXES = {
            {{14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7},
                    {0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8},
                    {4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0},
                    {15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13}},
            {{15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10},
                    {3, 13, 4, 7, 15, 2, 8, 14, 12, 0, 1, 10, 6, 9, 11, 5},
                    {0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15},
                    {13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9}},
            {{10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8},
                    {13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1},
                    {13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7},
                    {1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12}},
            {{7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15},
                    {13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9},
                    {10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4},
                    {3, 15, 0, 6, 10, 1, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14}},
            {{2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9},
                    {14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6},
                    {4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14},
                    {11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3}},
            {{12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11},
                    {10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8},
                    {9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6},
                    {4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13}},
            {{4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1},
                    {13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6},
                    {1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2},
                    {6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12}},
            {{13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7},
                    {1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2},
                    {7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8},
                    {2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11}},
    };

    private static int[] strToBt(String s) {
        int[] bt = new int[64];
        int len = Math.min(s.length(), 4);
        for (int i = 0; i < len; i++) {
            char code = s.charAt(i);
            for (int j = 0; j < 16; j++) {
                bt[16 * i + j] = (code >> (15 - j)) & 1;
            }
        }
        return bt;
    }

    private static List<int[]> getKeyBytes(String key) {
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < key.length(); i += 4) {
            out.add(strToBt(key.substring(i, Math.min(i + 4, key.length()))));
        }
        return out;
    }

    private static int[] initPermute(int[] original) {
        int[] ip = new int[64];
        int m = 1;
        int n = 0;
        for (int i = 0; i < 4; i++) {
            int k = 0;
            for (int j = 7; j >= 0; j--) {
                ip[i * 8 + k] = original[j * 8 + m];
                ip[i * 8 + k + 32] = original[j * 8 + n];
                k++;
            }
            m += 2;
            n += 2;
        }
        return ip;
    }

    private static int[] expandPermute(int[] right) {
        int[] ep = new int[48];
        for (int i = 0; i < 8; i++) {
            ep[i * 6] = i == 0 ? right[31] : right[i * 4 - 1];
            ep[i * 6 + 1] = right[i * 4];
            ep[i * 6 + 2] = right[i * 4 + 1];
            ep[i * 6 + 3] = right[i * 4 + 2];
            ep[i * 6 + 4] = right[i * 4 + 3];
            ep[i * 6 + 5] = i == 7 ? right[0] : right[i * 4 + 4];
        }
        return ep;
    }

    private static int[] xor(int[] a, int[] b) {
        int[] out = new int[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[i] ^ b[i];
        }
        return out;
    }

    private static int[] sBoxPermute(int[] in) {
        int[] out = new int[32];
        for (int m = 0; m < 8; m++) {
            int row = in[m * 6] * 2 + in[m * 6 + 5];
            int col = in[m * 6 + 1] * 8 + in[m * 6 + 2] * 4 + in[m * 6 + 3] * 2 + in[m * 6 + 4];
            int val = SBOXES[m][row][col];
            out[m * 4] = (val >> 3) & 1;
            out[m * 4 + 1] = (val >> 2) & 1;
            out[m * 4 + 2] = (val >> 1) & 1;
            out[m * 4 + 3] = val & 1;
        }
        return out;
    }

    private static int[] pPermute(int[] in) {
        int[] out = new int[32];
        for (int i = 0; i < 32; i++) {
            out[i] = in[P_SOURCE[i]];
        }
        return out;
    }

    private static int[] finallyPermute(int[] in) {
        int[] out = new int[64];
        for (int i = 0; i < 64; i++) {
            out[i] = in[FP_SOURCE[i]];
        }
        return out;
    }

    private static int[][] generateKeys(int[] keyByte) {
        int[] key = new int[56];
        for (int i = 0; i < 7; i++) {
            for (int j = 0; j < 8; j++) {
                key[i * 8 + j] = keyByte[8 * (7 - j) + i];
            }
        }
        int[][] keys = new int[16][48];
        for (int i = 0; i < 16; i++) {
            for (int s = 0; s < KEY_LOOP[i]; s++) {
                int leftHead = key[0];
                int rightHead = key[28];
                for (int k = 0; k < 27; k++) {
                    key[k] = key[k + 1];
                    key[28 + k] = key[29 + k];
                }
                key[27] = leftHead;
                key[55] = rightHead;
            }
            for (int j = 0; j < 48; j++) {
                keys[i][j] = key[PC2[j]];
            }
        }
        return keys;
    }

    private static int[] enc(int[] dataByte, int[] keyByte) {
        int[][] keys = generateKeys(keyByte);
        int[] ip = initPermute(dataByte);
        int[] left = new int[32];
        int[] right = new int[32];
        System.arraycopy(ip, 0, left, 0, 32);
        System.arraycopy(ip, 32, right, 0, 32);
        for (int i = 0; i < 16; i++) {
            int[] newLeft = right;
            int[] f = pPermute(sBoxPermute(xor(expandPermute(right), keys[i])));
            int[] newRight = xor(f, left);
            left = newLeft;
            right = newRight;
        }
        int[] combined = new int[64];
        System.arraycopy(right, 0, combined, 0, 32);
        System.arraycopy(left, 0, combined, 32, 32);
        return finallyPermute(combined);
    }

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private static String bt64ToHex(int[] bits) {
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 16; i++) {
            sb.append(HEX[bits[i * 4] * 8 + bits[i * 4 + 1] * 4 + bits[i * 4 + 2] * 2 + bits[i * 4 + 3]]);
        }
        return sb.toString();
    }

    public static String strEnc(String data, String key) {
        if (data == null || data.isEmpty()) {
            return "";
        }
        List<int[]> keyBytes = getKeyBytes(key == null ? "" : key);
        StringBuilder out = new StringBuilder();
        int len = data.length();
        if (len < 4) {
            out.append(processChunk(data, keyBytes));
        } else {
            int iterator = len / 4;
            for (int i = 0; i < iterator; i++) {
                out.append(processChunk(data.substring(i * 4, i * 4 + 4), keyBytes));
            }
            if (len % 4 > 0) {
                out.append(processChunk(data.substring(iterator * 4), keyBytes));
            }
        }
        return out.toString();
    }

    private static String processChunk(String chunk, List<int[]> keyBytes) {
        int[] temp = strToBt(chunk);
        for (int[] kb : keyBytes) {
            temp = enc(temp, kb);
        }
        return bt64ToHex(temp);
    }

    /** 返回 base64 编码的密文（与 KingoDES.encrypt 一致）。 */
    public static String encrypt(String data, String desKey) {
        String hex = strEnc(data, desKey);
        return Base64.getEncoder().encodeToString(hex.getBytes(StandardCharsets.UTF_8));
    }
}
