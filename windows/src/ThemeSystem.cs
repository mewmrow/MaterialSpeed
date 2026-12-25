using System;
using System.Windows.Media;
using Microsoft.Win32;

namespace MultiNicApp
{
    public class M3Palette
    {
        public string Key;
        public bool Dark;
        public Color Surface, SurfaceLow, SurfaceContainer, SurfaceHigh, SurfaceHighest;
        public Color OnSurface, OnSurfaceVariant, OutlineVariant;
        public Color Primary, OnPrimary, PrimaryContainer, OnPrimaryContainer;
        public Color Secondary, SecondaryContainer, OnSecondaryContainer;
        public Color Tertiary, TertiaryContainer, OnTertiaryContainer;

        public SolidColorBrush Brush(Color c)
        {
            var b = new SolidColorBrush(c);
            b.Freeze();
            return b;
        }

        public Color LinkAccent(int idx)
        {
            switch (idx % 4)
            {
                case 0: return Primary;
                case 1: return Tertiary;
                case 2: return Secondary;
                default: return Blend(Primary, Tertiary, 0.5);
            }
        }

        public static Color Blend(Color c1, Color c2, double t)
        {
            if (t <= 0) return c1;
            if (t >= 1) return c2;
            byte a = (byte)(c1.A + (c2.A - c1.A) * t);
            byte r = (byte)(c1.R + (c2.R - c1.R) * t);
            byte g = (byte)(c1.G + (c2.G - c1.G) * t);
            byte b = (byte)(c1.B + (c2.B - c1.B) * t);
            return Color.FromArgb(a, r, g, b);
        }
    }

    public static class ThemeSystem
    {
        private static Color Hex(string h) { return (Color)ColorConverter.ConvertFromString(h); }

        public static bool IsSystemDark()
        {
            try
            {
                object v = Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "AppsUseLightTheme", 0);
                if (v is int) return ((int)v) == 0;
            }
            catch { }
            return true;
        }

        private static M3Palette Make(string key, bool dark,
            string s, string sl, string sc, string sh, string shh,
            string os, string osv, string ov,
            string p, string op, string pc, string opc,
            string sec, string sc2, string osc2,
            string t, string tc, string otc)
        {
            return new M3Palette
            {
                Key = key, Dark = dark,
                Surface = Hex(s), SurfaceLow = Hex(sl), SurfaceContainer = Hex(sc), SurfaceHigh = Hex(sh), SurfaceHighest = Hex(shh),
                OnSurface = Hex(os), OnSurfaceVariant = Hex(osv), OutlineVariant = Hex(ov),
                Primary = Hex(p), OnPrimary = Hex(op), PrimaryContainer = Hex(pc), OnPrimaryContainer = Hex(opc),
                Secondary = Hex(sec), SecondaryContainer = Hex(sc2), OnSecondaryContainer = Hex(osc2),
                Tertiary = Hex(t), TertiaryContainer = Hex(tc), OnTertiaryContainer = Hex(otc)
            };
        }

        public static M3Palette Get(string key, bool dark)
        {
            if (key == "blue")
                return dark
                    ? Make("blue", true, "#111318","#191C20","#1D2024","#282A2F","#33353A","#E2E2E9","#C4C6D0","#44474E","#AAC7FF","#0A305F","#284777","#D6E3FF","#BEC6DC","#3E4759","#DAE2F9","#DDBCE0","#573E5C","#FAD8FD")
                    : Make("blue", false,"#F9F9FF","#F3F3FA","#EDEDF4","#E7E8EE","#E2E2E9","#191C20","#44474E","#C4C6D0","#415F91","#FFFFFF","#D6E3FF","#001B3E","#565F71","#DAE2F9","#131C2B","#705575","#FAD8FD","#28132E");
            if (key == "teal")
                return dark
                    ? Make("teal", true, "#0E1415","#171D1E","#1B2122","#252B2C","#303637","#DEE3E5","#BFC8CA","#3F484A","#82D3E0","#00363D","#004F58","#9EEFFD","#B1CBD0","#334B4F","#CDE7EC","#BCC5EB","#3C4665","#DBE1FF")
                    : Make("teal", false,"#F5FAFB","#EFF5F6","#E9EFF0","#E3E9EA","#DEE3E5","#171D1E","#3F484A","#BFC8CA","#006874","#FFFFFF","#9EEFFD","#001F24","#4A6267","#CDE7EC","#051F23","#525E7D","#DBE1FF","#0E1B37");
            if (key == "coral")
                return dark
                    ? Make("coral", true, "#1A110F","#231917","#271D1B","#322825","#3D322F","#F1DFDA","#D8C2BC","#53433F","#FFB5A0","#561F0F","#723523","#FFDBD1","#E7BDB2","#5D4037","#FFDBD1","#D8C58D","#534619","#F5E1A7")
                    : Make("coral", false,"#FFF8F6","#FFF1ED","#FCEAE5","#F7E4DF","#F1DFDA","#231917","#53433F","#D8C2BC","#8F4C38","#FFFFFF","#FFDBD1","#3A0B01","#77574E","#FFDBD1","#2C150F","#6C5D2F","#F5E1A7","#231B00");
            if (key == "green")
                return dark
                    ? Make("green", true, "#11140E","#1A1D16","#1E211A","#282B24","#33362F","#E2E3D8","#C4C8BA","#44483D","#B1D18A","#1F3701","#354E16","#CDEDA3","#BFCBAD","#404A33","#DCE7C8","#A0D0CB","#1F4E4B","#BCECE7")
                    : Make("green", false,"#F9FAEF","#F3F4E9","#EEEFE3","#E8E9DE","#E2E3D8","#1A1C16","#44483D","#C4C8BA","#4C662B","#FFFFFF","#CDEDA3","#102000","#586249","#DCE7C8","#151E0B","#386663","#BCECE7","#00201E");
            return dark
                ? Make("violet", true, "#141218","#1D1B20","#211F26","#2B2930","#36343B","#E6E0E9","#CAC4D0","#49454F","#D0BCFF","#381E72","#4F378B","#EADDFF","#CCC2DC","#4A4458","#E8DEF8","#EFB8C8","#633B48","#FFD8E4")
                : Make("violet", false,"#FEF7FF","#F7F2FA","#F3EDF7","#ECE6F0","#E6E0E9","#1D1B20","#49454F","#CAC4D0","#6750A4","#FFFFFF","#EADDFF","#21005D","#625B71","#E8DEF8","#1D192B","#7D5260","#FFD8E4","#31111D");
        }
    }
}
