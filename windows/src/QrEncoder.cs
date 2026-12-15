using System;
using System.Collections.Generic;
using System.Text;

namespace MaterialSpeed
{
    public static class QrEncoder
    {
        private static readonly int[] DataCapacity = { 0, 19, 34, 55, 80, 108 };
        private static readonly int[] EccCount     = { 0, 7, 10, 15, 20, 26 };
        private static readonly int[][] AlignPos   =
        {
            new int[0],
            new int[0],
            new[] { 6, 18 },
            new[] { 6, 22 },
            new[] { 6, 26 },
            new[] { 6, 30 }
        };
        private static readonly int[] FormatBitsL =
        {
            0x77C4, 0x72F3, 0x7DAA, 0x789D, 0x662F, 0x6318, 0x6C41, 0x6976
        };

        public static bool[,] Encode(string text)
        {
            byte[] payload = Encoding.UTF8.GetBytes(text ?? "");
            int version = 0;
            for (int v = 1; v <= 5; v++)
            {
                if (4 + 8 + payload.Length * 8 <= DataCapacity[v] * 8) { version = v; break; }
            }
            if (version == 0) { version = 5; Array.Resize(ref payload, 106); }

            int dataCap = DataCapacity[version];
            int eccLen = EccCount[version];

            var bits = new List<bool>(dataCap * 8);
            AppendBits(bits, 0x4, 4);
            AppendBits(bits, payload.Length, 8);
            for (int i = 0; i < payload.Length; i++) AppendBits(bits, payload[i], 8);

            int term = Math.Min(4, dataCap * 8 - bits.Count);
            for (int i = 0; i < term; i++) bits.Add(false);
            while (bits.Count % 8 != 0) bits.Add(false);

            byte[] dataBytes = new byte[dataCap];
            int byteCount = bits.Count / 8;
            for (int i = 0; i < byteCount; i++)
            {
                int b = 0;
                for (int j = 0; j < 8; j++) b = (b << 1) | (bits[i * 8 + j] ? 1 : 0);
                dataBytes[i] = (byte)b;
            }
            for (int i = byteCount; i < dataCap; i++)
                dataBytes[i] = (byte)((i - byteCount) % 2 == 0 ? 0xEC : 0x11);

            byte[] eccBytes = ComputeReedSolomon(dataBytes, eccLen);
            byte[] all = new byte[dataCap + eccLen];
            Buffer.BlockCopy(dataBytes, 0, all, 0, dataCap);
            Buffer.BlockCopy(eccBytes, 0, all, dataCap, eccLen);

            int size = 17 + version * 4;
            bool[,] modules = new bool[size, size];
            bool[,] isFunc = new bool[size, size];

            DrawFunctionPatterns(modules, isFunc, version, size);
            PlaceDataBits(modules, isFunc, all, size);

            int bestPenalty = int.MaxValue;
            bool[,] bestMatrix = null;
            for (int mask = 0; mask < 8; mask++)
            {
                bool[,] trial = (bool[,])modules.Clone();
                ApplyMask(trial, isFunc, mask, size);
                DrawFormatBits(trial, mask, size);
                int p = EvaluatePenalty(trial, size);
                if (p < bestPenalty) { bestPenalty = p; bestMatrix = trial; }
            }
            return bestMatrix;
        }

        private static void AppendBits(List<bool> bits, int val, int len)
        {
            for (int i = len - 1; i >= 0; i--) bits.Add(((val >> i) & 1) != 0);
        }

        private static void SetFunc(bool[,] m, bool[,] f, int x, int y, bool dark)
        {
            if (x < 0 || y < 0 || x >= m.GetLength(0) || y >= m.GetLength(0)) return;
            m[y, x] = dark;
            f[y, x] = true;
        }

        private static void DrawFinder(bool[,] m, bool[,] f, int cx, int cy)
        {
            for (int dy = -4; dy <= 4; dy++)
                for (int dx = -4; dx <= 4; dx++)
                {
                    int d = Math.Max(Math.Abs(dx), Math.Abs(dy));
                    SetFunc(m, f, cx + dx, cy + dy, d != 2 && d != 4);
                }
        }

        private static void DrawAlignment(bool[,] m, bool[,] f, int cx, int cy)
        {
            for (int dy = -2; dy <= 2; dy++)
                for (int dx = -2; dx <= 2; dx++)
                {
                    int d = Math.Max(Math.Abs(dx), Math.Abs(dy));
                    SetFunc(m, f, cx + dx, cy + dy, d != 1);
                }
        }

        private static void DrawFunctionPatterns(bool[,] m, bool[,] f, int version, int size)
        {
            for (int i = 0; i < size; i++) { SetFunc(m, f, 6, i, i % 2 == 0); SetFunc(m, f, i, 6, i % 2 == 0); }
            DrawFinder(m, f, 3, 3);
            DrawFinder(m, f, size - 4, 3);
            DrawFinder(m, f, 3, size - 4);

            int[] pos = AlignPos[version];
            for (int i = 0; i < pos.Length; i++)
                for (int j = 0; j < pos.Length; j++)
                {
                    if ((i == 0 && j == 0) || (i == 0 && j == pos.Length - 1) || (i == pos.Length - 1 && j == 0)) continue;
                    DrawAlignment(m, f, pos[i], pos[j]);
                }

            for (int i = 0; i <= 8; i++) if (i != 6) { f[8, i] = true; f[i, 8] = true; }
            for (int i = 0; i < 8; i++) f[8, size - 1 - i] = true;
            for (int i = 0; i < 7; i++) f[size - 1 - i, 8] = true;
            SetFunc(m, f, 8, size - 8, true);
        }

        private static void PlaceDataBits(bool[,] m, bool[,] f, byte[] codewords, int size)
        {
            int bitIdx = 0;
            int totalBits = codewords.Length * 8;
            bool upward = true;
            for (int right = size - 1; right >= 1; right -= 2)
            {
                if (right == 6) right = 5;
                for (int step = 0; step < size; step++)
                {
                    int y = upward ? (size - 1 - step) : step;
                    for (int colOffset = 0; colOffset < 2; colOffset++)
                    {
                        int x = right - colOffset;
                        if (!f[y, x])
                        {
                            bool bit = false;
                            if (bitIdx < totalBits)
                            {
                                bit = ((codewords[bitIdx >> 3] >> (7 - (bitIdx & 7))) & 1) != 0;
                                bitIdx++;
                            }
                            m[y, x] = bit;
                        }
                    }
                }
                upward = !upward;
            }
        }

        private static void ApplyMask(bool[,] m, bool[,] f, int mask, int size)
        {
            for (int y = 0; y < size; y++)
                for (int x = 0; x < size; x++)
                {
                    if (f[y, x]) continue;
                    bool inv = false;
                    switch (mask)
                    {
                        case 0: inv = (x + y) % 2 == 0; break;
                        case 1: inv = y % 2 == 0; break;
                        case 2: inv = x % 3 == 0; break;
                        case 3: inv = (x + y) % 3 == 0; break;
                        case 4: inv = ((y / 2) + (x / 3)) % 2 == 0; break;
                        case 5: inv = ((x * y) % 2) + ((x * y) % 3) == 0; break;
                        case 6: inv = (((x * y) % 2) + ((x * y) % 3)) % 2 == 0; break;
                        case 7: inv = (((x + y) % 2) + ((x * y) % 3)) % 2 == 0; break;
                    }
                    if (inv) m[y, x] = !m[y, x];
                }
        }

        private static void DrawFormatBits(bool[,] m, int mask, int size)
        {
            int data = FormatBitsL[mask];
            for (int i = 0; i <= 5; i++) m[8, i] = ((data >> (14 - i)) & 1) != 0;
            m[8, 7] = ((data >> 8) & 1) != 0;
            m[8, 8] = ((data >> 7) & 1) != 0;
            m[7, 8] = ((data >> 6) & 1) != 0;
            for (int i = 9; i < 15; i++) m[14 - i, 8] = ((data >> (14 - i)) & 1) != 0;
            for (int i = 0; i < 8; i++) m[8, size - 1 - i] = ((data >> i) & 1) != 0;
            for (int i = 8; i < 15; i++) m[size - 15 + i, 8] = ((data >> i) & 1) != 0;
        }

        private static int EvaluatePenalty(bool[,] m, int size)
        {
            int penalty = 0;
            for (int y = 0; y < size; y++)
            {
                int run = 1;
                for (int x = 1; x < size; x++)
                {
                    if (m[y, x] == m[y, x - 1]) run++;
                    else { if (run >= 5) penalty += 3 + (run - 5); run = 1; }
                }
                if (run >= 5) penalty += 3 + (run - 5);
            }
            for (int x = 0; x < size; x++)
            {
                int run = 1;
                for (int y = 1; y < size; y++)
                {
                    if (m[y, x] == m[y - 1, x]) run++;
                    else { if (run >= 5) penalty += 3 + (run - 5); run = 1; }
                }
                if (run >= 5) penalty += 3 + (run - 5);
            }
            for (int y = 0; y < size - 1; y++)
                for (int x = 0; x < size - 1; x++)
                {
                    bool c = m[y, x];
                    if (c == m[y, x + 1] && c == m[y + 1, x] && c == m[y + 1, x + 1]) penalty += 3;
                }
            return penalty;
        }

        private static byte[] ComputeReedSolomon(byte[] data, int degree)
        {
            byte[] gen = new byte[degree];
            gen[degree - 1] = 1;
            int root = 1;
            for (int i = 0; i < degree; i++)
            {
                for (int j = 0; j < degree; j++)
                {
                    gen[j] = GfMul(gen[j], (byte)root);
                    if (j + 1 < degree) gen[j] ^= gen[j + 1];
                }
                root = GfMul((byte)root, 2);
            }
            byte[] rem = new byte[degree];
            for (int i = 0; i < data.Length; i++)
            {
                byte factor = (byte)(data[i] ^ rem[0]);
                Array.Copy(rem, 1, rem, 0, degree - 1);
                rem[degree - 1] = 0;
                for (int j = 0; j < degree; j++) rem[j] ^= GfMul(gen[j], factor);
            }
            return rem;
        }

        private static byte GfMul(byte x, byte y)
        {
            int z = 0;
            for (int i = 7; i >= 0; i--)
            {
                z = (z << 1) ^ ((z >> 7) * 0x11D);
                z ^= ((y >> i) & 1) * x;
            }
            return (byte)z;
        }
    }
}
