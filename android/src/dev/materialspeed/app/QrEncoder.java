package dev.materialspeed.app;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class QrEncoder {
    private static final int[] DATA_CAP = {0, 19, 34, 55, 80, 108};
    private static final int[] ECC_LEN  = {0, 7, 10, 15, 20, 26};
    private static final int[][] ALIGN  = {{}, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}};
    private static final int[] FMT_L    = {0x77C4, 0x72F3, 0x7DAA, 0x789D, 0x662F, 0x6318, 0x6C41, 0x6976};

    public static boolean[][] encode(String text) {
        byte[] payload = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        int ver = 0;
        for (int v = 1; v <= 5; v++) {
            if (4 + 8 + payload.length * 8 <= DATA_CAP[v] * 8) { ver = v; break; }
        }
        if (ver == 0) { ver = 5; payload = Arrays.copyOf(payload, 106); }

        int dataCap = DATA_CAP[ver];
        int eccLen = ECC_LEN[ver];
        boolean[] bits = new boolean[dataCap * 8];
        int bc = 0;
        bc = putBits(bits, bc, 0x4, 4);
        bc = putBits(bits, bc, payload.length, 8);
        for (byte b : payload) bc = putBits(bits, bc, b & 0xFF, 8);

        byte[] data = new byte[dataCap];
        int usedBytes = (bc + 7) / 8;
        for (int i = 0; i < usedBytes && i < dataCap; i++) {
            int val = 0;
            for (int j = 0; j < 8; j++) val = (val << 1) | (bits[i * 8 + j] ? 1 : 0);
            data[i] = (byte) val;
        }
        for (int i = usedBytes; i < dataCap; i++)
            data[i] = (byte) (((i - usedBytes) % 2 == 0) ? 0xEC : 0x11);

        byte[] ecc = rsEcc(data, eccLen);
        byte[] all = new byte[dataCap + eccLen];
        System.arraycopy(data, 0, all, 0, dataCap);
        System.arraycopy(ecc, 0, all, dataCap, eccLen);

        int size = 17 + ver * 4;
        boolean[][] m = new boolean[size][size];
        boolean[][] f = new boolean[size][size];

        drawFunctions(m, f, ver, size);
        placeData(m, f, all, size);

        int bestP = Integer.MAX_VALUE;
        boolean[][] best = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] trial = new boolean[size][size];
            for (int y = 0; y < size; y++) System.arraycopy(m[y], 0, trial[y], 0, size);
            applyMask(trial, f, mask, size);
            drawFormat(trial, mask, size);
            int p = penalty(trial, size);
            if (p < bestP) { bestP = p; best = trial; }
        }
        return best;
    }

    private static int putBits(boolean[] bits, int pos, int val, int len) {
        for (int i = len - 1; i >= 0; i--) bits[pos++] = ((val >> i) & 1) != 0;
        return pos;
    }

    private static void setF(boolean[][] m, boolean[][] f, int x, int y, boolean dark) {
        if (x < 0 || y < 0 || x >= m.length || y >= m.length) return;
        m[y][x] = dark;
        f[y][x] = true;
    }

    private static void finder(boolean[][] m, boolean[][] f, int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++)
            for (int dx = -4; dx <= 4; dx++) {
                int d = Math.max(Math.abs(dx), Math.abs(dy));
                setF(m, f, cx + dx, cy + dy, d != 2 && d != 4);
            }
    }

    private static void align(boolean[][] m, boolean[][] f, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++) {
                int d = Math.max(Math.abs(dx), Math.abs(dy));
                setF(m, f, cx + dx, cy + dy, d != 1);
            }
    }

    private static void drawFunctions(boolean[][] m, boolean[][] f, int ver, int size) {
        for (int i = 0; i < size; i++) { setF(m, f, 6, i, i % 2 == 0); setF(m, f, i, 6, i % 2 == 0); }
        finder(m, f, 3, 3);
        finder(m, f, size - 4, 3);
        finder(m, f, 3, size - 4);
        int[] pos = ALIGN[ver];
        for (int i = 0; i < pos.length; i++)
            for (int j = 0; j < pos.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == pos.length - 1) || (i == pos.length - 1 && j == 0)) continue;
                align(m, f, pos[i], pos[j]);
            }
        for (int i = 0; i <= 8; i++) if (i != 6) { f[8][i] = true; f[i][8] = true; }
        for (int i = 0; i < 8; i++) f[8][size - 1 - i] = true;
        for (int i = 0; i < 7; i++) f[size - 1 - i][8] = true;
        setF(m, f, 8, size - 8, true);
    }

    private static void placeData(boolean[][] m, boolean[][] f, byte[] cw, int size) {
        int bitIdx = 0, total = cw.length * 8;
        boolean up = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int step = 0; step < size; step++) {
                int y = up ? (size - 1 - step) : step;
                for (int co = 0; co < 2; co++) {
                    int x = right - co;
                    if (!f[y][x]) {
                        boolean bit = false;
                        if (bitIdx < total) {
                            bit = (((cw[bitIdx >> 3] & 0xFF) >> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        m[y][x] = bit;
                    }
                }
            }
            up = !up;
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] f, int mask, int size) {
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                if (f[y][x]) continue;
                boolean inv = false;
                switch (mask) {
                    case 0: inv = (x + y) % 2 == 0; break;
                    case 1: inv = y % 2 == 0; break;
                    case 2: inv = x % 3 == 0; break;
                    case 3: inv = (x + y) % 3 == 0; break;
                    case 4: inv = ((y / 2) + (x / 3)) % 2 == 0; break;
                    case 5: inv = ((x * y) % 2) + ((x * y) % 3) == 0; break;
                    case 6: inv = (((x * y) % 2) + ((x * y) % 3)) % 2 == 0; break;
                    case 7: inv = (((x + y) % 2) + ((x * y) % 3)) % 2 == 0; break;
                }
                if (inv) m[y][x] = !m[y][x];
            }
    }

    private static void drawFormat(boolean[][] m, int mask, int size) {
        int d = FMT_L[mask];
        for (int i = 0; i <= 5; i++) m[8][i] = ((d >> (14 - i)) & 1) != 0;
        m[8][7] = ((d >> 8) & 1) != 0;
        m[8][8] = ((d >> 7) & 1) != 0;
        m[7][8] = ((d >> 6) & 1) != 0;
        for (int i = 9; i < 15; i++) m[14 - i][8] = ((d >> (14 - i)) & 1) != 0;
        for (int i = 0; i < 8; i++) m[8][size - 1 - i] = ((d >> i) & 1) != 0;
        for (int i = 8; i < 15; i++) m[size - 15 + i][8] = ((d >> i) & 1) != 0;
    }

    private static int penalty(boolean[][] m, int size) {
        int p = 0;
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (m[y][x] == m[y][x - 1]) run++;
                else { if (run >= 5) p += 3 + (run - 5); run = 1; }
            }
            if (run >= 5) p += 3 + (run - 5);
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (m[y][x] == m[y - 1][x]) run++;
                else { if (run >= 5) p += 3 + (run - 5); run = 1; }
            }
            if (run >= 5) p += 3 + (run - 5);
        }
        for (int y = 0; y < size - 1; y++)
            for (int x = 0; x < size - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) p += 3;
            }
        return p;
    }

    private static byte[] rsEcc(byte[] data, int deg) {
        int[] gen = new int[deg];
        gen[deg - 1] = 1;
        int root = 1;
        for (int i = 0; i < deg; i++) {
            for (int j = 0; j < deg; j++) {
                gen[j] = gfMul(gen[j], root);
                if (j + 1 < deg) gen[j] ^= gen[j + 1];
            }
            root = gfMul(root, 2);
        }
        int[] rem = new int[deg];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, deg - 1);
            rem[deg - 1] = 0;
            for (int j = 0; j < deg; j++) rem[j] ^= gfMul(gen[j], factor);
        }
        byte[] out = new byte[deg];
        for (int i = 0; i < deg; i++) out[i] = (byte) rem[i];
        return out;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >> 7) * 0x11D);
            z ^= ((y >> i) & 1) * x;
        }
        return z & 0xFF;
    }
}
