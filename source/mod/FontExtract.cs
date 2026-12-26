// Copies the game's HUD font out of the player's own installed copy, so nothing from the game has to be shipped
// and no PC is needed. Reads assets/bin/Data/data.unity3d (a UnityFS bundle) block by block and looks for the
// TrueType file inside it. Plain .NET only, so it can be checked on a PC against the same APK.
using System;
using System.IO;
using System.IO.Compression;
using System.Text;

namespace ThorCompanion
{
    static class FontExtract
    {
        const string Entry = "assets/bin/Data/data.unity3d", Family = "VCR OSD Mono";
        const int MaxFont = 1 << 20;

        /// <summary>Writes the font to "target". False if this copy of the game does not hold it.</summary>
        public static bool Run(string apk, string target)
        {
            using var zip = ZipFile.OpenRead(apk);
            var entry = zip.GetEntry(Entry);
            if (entry == null) return false;
            using var stream = entry.Open();
            var font = Search(stream);
            if (font == null) return false;
            // Written beside the target first, so an interrupted copy is never mistaken for a font.
            File.WriteAllBytes(target + ".part", font);
            File.Move(target + ".part", target, true);
            return true;
        }

        static byte[] Search(Stream stream)
        {
            long position = 0;
            byte[] Take(int count)
            {
                var data = new byte[count];
                for (int got = 0; got < count;)
                {
                    int n = stream.Read(data, got, count - got);
                    if (n <= 0) throw new EndOfStreamException();
                    got += n;
                }
                position += count;
                return data;
            }
            uint Number() { var b = Take(4); return (uint)(b[0] << 24 | b[1] << 16 | b[2] << 8 | b[3]); }
            string Text() { var s = new StringBuilder(); for (byte c; (c = Take(1)[0]) != 0;) s.Append((char)c); return s.ToString(); }
            void Align() { int skip = (int)((16 - position % 16) % 16); if (skip > 0) Take(skip); }

            if (Text() != "UnityFS") return null;
            uint version = Number();
            Text(); Text();
            Take(8); // bundle size
            int packed = (int)Number(), unpacked = (int)Number();
            uint flags = Number();
            if (version >= 7) Align();
            if ((flags & 0x80) != 0) return null; // block list at the end: not how this game is built
            var info = Unpack(Take(packed), unpacked, (int)(flags & 0x3F));
            if (info == null) return null;
            if ((flags & 0x200) != 0) Align();

            int At(int o) => info[o] << 24 | info[o + 1] << 16 | info[o + 2] << 8 | info[o + 3];
            int blocks = At(16);
            // Holds the tail of what has been read, long enough for a font that straddles blocks.
            var window = new MemoryStream();
            int scanned = 0;
            for (int i = 0; i < blocks; i++)
            {
                int o = 20 + i * 10;
                var block = Unpack(Take(At(o + 4)), At(o), info[o + 9] & 0x3F);
                if (block == null) return null;
                window.Write(block, 0, block.Length);
                var found = Scan(window.GetBuffer(), (int)window.Length, ref scanned, i == blocks - 1);
                if (found != null) return found;
                if (scanned > MaxFont)
                {
                    var tail = new MemoryStream();
                    tail.Write(window.GetBuffer(), scanned, (int)window.Length - scanned);
                    window = tail;
                    scanned = 0;
                }
            }
            return null;
        }

        // Moves "from" forward over everything that is certainly not the start of the font.
        static byte[] Scan(byte[] data, int length, ref int from, bool last)
        {
            for (; from + 12 <= length; from++)
            {
                int p = from;
                if (data[p] != 0 || data[p + 1] != 1 || data[p + 2] != 0 || data[p + 3] != 0 || data[p + 4] != 0) continue;
                int tables = data[p + 5];
                if (tables < 4 || tables > 64) continue;
                if (p + 12 + tables * 16 > length) { if (last) continue; return null; }

                int U(int o) => data[o] << 24 | data[o + 1] << 16 | data[o + 2] << 8 | data[o + 3];
                long end = 0;
                int names = -1;
                bool valid = true;
                for (int t = 0; t < tables && valid; t++)
                {
                    int record = p + 12 + t * 16;
                    long offset = (uint)U(record + 8), size = (uint)U(record + 12);
                    valid = offset >= 12 && offset + size <= MaxFont;
                    end = Math.Max(end, offset + size);
                    if (U(record) == 0x6E616D65) names = (int)offset; // "name"
                }
                if (!valid || names < 0) continue;
                if (p + end > length) { if (last) continue; return null; } // wait for the rest of it
                if (IsFamily(data, p + names, p + (int)end))
                {
                    var font = new byte[end];
                    Array.Copy(data, p, font, 0, (int)end);
                    return font;
                }
            }
            return null;
        }

        static bool IsFamily(byte[] d, int table, int end)
        {
            int U16(int o) => d[o] << 8 | d[o + 1];
            if (table + 6 > end) return false;
            int count = U16(table + 2), strings = table + U16(table + 4);
            for (int i = 0; i < count && table + 18 + i * 12 <= end; i++)
            {
                int r = table + 6 + i * 12;
                if (U16(r + 6) != 1) continue; // 1 = family name
                int size = U16(r + 8), at = strings + U16(r + 10);
                if (at + size > end) continue;
                var encoding = U16(r) == 1 ? Encoding.Latin1 : Encoding.BigEndianUnicode;
                if (encoding.GetString(d, at, size) == Family) return true;
            }
            return false;
        }

        // Stored or LZ4 (the two Unity uses for player data here).
        static byte[] Unpack(byte[] source, int size, int kind)
        {
            if (kind == 0) return source;
            if (kind != 2 && kind != 3) return null;
            var output = new byte[size];
            int s = 0, o = 0;
            while (s < source.Length)
            {
                int token = source[s++];
                int literals = token >> 4;
                if (literals == 15) { int b; do literals += b = source[s++]; while (b == 255); }
                Array.Copy(source, s, output, o, literals);
                s += literals; o += literals;
                if (s >= source.Length) break;
                int back = source[s] | source[s + 1] << 8;
                s += 2;
                int match = token & 15;
                if (match == 15) { int b; do match += b = source[s++]; while (b == 255); }
                for (match += 4; match > 0; match--, o++) output[o] = output[o - back];
            }
            return output;
        }
    }
}
