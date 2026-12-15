using System;
using System.Windows.Media;

namespace MaterialSpeed
{
    public class M3Palette
    {
        public string Key;
        public Color Surface;
        public Color SurfaceLow;
        public Color SurfaceContainer;
        public Color SurfaceHigh;
        public Color SurfaceHighest;
        public Color OnSurface;
        public Color OnSurfaceVariant;
        public Color OutlineVariant;

        public Color Primary;
        public Color OnPrimary;
        public Color PrimaryContainer;
        public Color OnPrimaryContainer;

        public Color Secondary;
        public Color SecondaryContainer;
        public Color OnSecondaryContainer;

        public Color Tertiary;
        public Color TertiaryContainer;
        public Color OnTertiaryContainer;

        public SolidColorBrush Brush(Color c)
        {
            var b = new SolidColorBrush(c);
            b.Freeze();
            return b;
        }
    }

    public static class ThemeSystem
    {
        private static Color Hex(string h)
        {
            return (Color)ColorConverter.ConvertFromString(h);
        }

        public static M3Palette Get(string key, bool dark)
        {
            if (key == "blue")  return dark ? BlueDark()  : BlueLight();
            if (key == "teal")  return dark ? TealDark()  : TealLight();
            if (key == "coral") return dark ? CoralDark() : CoralLight();
            if (key == "green") return dark ? GreenDark() : GreenLight();
            return dark ? VioletDark() : VioletLight();
        }

        private static M3Palette VioletDark()
        {
            return new M3Palette
            {
                Key = "violet",
                Surface = Hex("#141218"),
                SurfaceLow = Hex("#1D1B20"),
                SurfaceContainer = Hex("#211F26"),
                SurfaceHigh = Hex("#2B2930"),
                SurfaceHighest = Hex("#36343B"),
                OnSurface = Hex("#E6E0E9"),
                OnSurfaceVariant = Hex("#CAC4D0"),
                OutlineVariant = Hex("#49454F"),
                Primary = Hex("#D0BCFF"),
                OnPrimary = Hex("#381E72"),
                PrimaryContainer = Hex("#4F378B"),
                OnPrimaryContainer = Hex("#EADDFF"),
                Secondary = Hex("#CCC2DC"),
                SecondaryContainer = Hex("#4A4458"),
                OnSecondaryContainer = Hex("#E8DEF8"),
                Tertiary = Hex("#EFB8C8"),
                TertiaryContainer = Hex("#633B48"),
                OnTertiaryContainer = Hex("#FFD8E4")
            };
        }

        private static M3Palette VioletLight()
        {
            return new M3Palette
            {
                Key = "violet",
                Surface = Hex("#FEF7FF"),
                SurfaceLow = Hex("#F7F2FA"),
                SurfaceContainer = Hex("#F3EDF7"),
                SurfaceHigh = Hex("#ECE6F0"),
                SurfaceHighest = Hex("#E6E0E9"),
                OnSurface = Hex("#1D1B20"),
                OnSurfaceVariant = Hex("#49454F"),
                OutlineVariant = Hex("#CAC4D0"),
                Primary = Hex("#6750A4"),
                OnPrimary = Hex("#FFFFFF"),
                PrimaryContainer = Hex("#EADDFF"),
                OnPrimaryContainer = Hex("#21005D"),
                Secondary = Hex("#625B71"),
                SecondaryContainer = Hex("#E8DEF8"),
                OnSecondaryContainer = Hex("#1D192B"),
                Tertiary = Hex("#7D5260"),
                TertiaryContainer = Hex("#FFD8E4"),
                OnTertiaryContainer = Hex("#31111D")
            };
        }

        private static M3Palette BlueDark()
        {
            return new M3Palette
            {
                Key = "blue",
                Surface = Hex("#111318"),
                SurfaceLow = Hex("#191C20"),
                SurfaceContainer = Hex("#1D2024"),
                SurfaceHigh = Hex("#282A2F"),
                SurfaceHighest = Hex("#33353A"),
                OnSurface = Hex("#E2E2E9"),
                OnSurfaceVariant = Hex("#C4C6D0"),
                OutlineVariant = Hex("#44474E"),
                Primary = Hex("#AAC7FF"),
                OnPrimary = Hex("#0A305F"),
                PrimaryContainer = Hex("#284777"),
                OnPrimaryContainer = Hex("#D6E3FF"),
                Secondary = Hex("#BEC6DC"),
                SecondaryContainer = Hex("#3E4759"),
                OnSecondaryContainer = Hex("#DAE2F9"),
                Tertiary = Hex("#DDBCE0"),
                TertiaryContainer = Hex("#573E5C"),
                OnTertiaryContainer = Hex("#FAD8FD")
            };
        }

        private static M3Palette BlueLight()
        {
            return new M3Palette
            {
                Key = "blue",
                Surface = Hex("#F9F9FF"),
                SurfaceLow = Hex("#F3F3FA"),
                SurfaceContainer = Hex("#EDEDF4"),
                SurfaceHigh = Hex("#E7E8EE"),
                SurfaceHighest = Hex("#E2E2E9"),
                OnSurface = Hex("#191C20"),
                OnSurfaceVariant = Hex("#44474E"),
                OutlineVariant = Hex("#C4C6D0"),
                Primary = Hex("#415F91"),
                OnPrimary = Hex("#FFFFFF"),
                PrimaryContainer = Hex("#D6E3FF"),
                OnPrimaryContainer = Hex("#001B3E"),
                Secondary = Hex("#565F71"),
                SecondaryContainer = Hex("#DAE2F9"),
                OnSecondaryContainer = Hex("#131C2B"),
                Tertiary = Hex("#705575"),
                TertiaryContainer = Hex("#FAD8FD"),
                OnTertiaryContainer = Hex("#28132E")
            };
        }

        private static M3Palette TealDark()
        {
            return new M3Palette
            {
                Key = "teal",
                Surface = Hex("#0E1415"),
                SurfaceLow = Hex("#171D1E"),
                SurfaceContainer = Hex("#1B2122"),
                SurfaceHigh = Hex("#252B2C"),
                SurfaceHighest = Hex("#303637"),
                OnSurface = Hex("#DEE3E5"),
                OnSurfaceVariant = Hex("#BFC8CA"),
                OutlineVariant = Hex("#3F484A"),
                Primary = Hex("#82D3E0"),
                OnPrimary = Hex("#00363D"),
                PrimaryContainer = Hex("#004F58"),
                OnPrimaryContainer = Hex("#9EEFFD"),
                Secondary = Hex("#B1CBD0"),
                SecondaryContainer = Hex("#334B4F"),
                OnSecondaryContainer = Hex("#CDE7EC"),
                Tertiary = Hex("#BCC5EB"),
                TertiaryContainer = Hex("#3C4665"),
                OnTertiaryContainer = Hex("#DBE1FF")
            };
        }

        private static M3Palette TealLight()
        {
            return new M3Palette
            {
                Key = "teal",
                Surface = Hex("#F5FAFB"),
                SurfaceLow = Hex("#EFF5F6"),
                SurfaceContainer = Hex("#E9EFF0"),
                SurfaceHigh = Hex("#E3E9EA"),
                SurfaceHighest = Hex("#DEE3E5"),
                OnSurface = Hex("#171D1E"),
                OnSurfaceVariant = Hex("#3F484A"),
                OutlineVariant = Hex("#BFC8CA"),
                Primary = Hex("#006874"),
                OnPrimary = Hex("#FFFFFF"),
                PrimaryContainer = Hex("#9EEFFD"),
                OnPrimaryContainer = Hex("#001F24"),
                Secondary = Hex("#4A6267"),
                SecondaryContainer = Hex("#CDE7EC"),
                OnSecondaryContainer = Hex("#051F23"),
                Tertiary = Hex("#525E7D"),
                TertiaryContainer = Hex("#DBE1FF"),
                OnTertiaryContainer = Hex("#0E1B37")
            };
        }

        private static M3Palette CoralDark()
        {
            return new M3Palette
            {
                Key = "coral",
                Surface = Hex("#1A110F"),
                SurfaceLow = Hex("#231917"),
                SurfaceContainer = Hex("#271D1B"),
                SurfaceHigh = Hex("#322825"),
                SurfaceHighest = Hex("#3D322F"),
                OnSurface = Hex("#F1DFDA"),
                OnSurfaceVariant = Hex("#D8C2BC"),
                OutlineVariant = Hex("#53433F"),
                Primary = Hex("#FFB5A0"),
                OnPrimary = Hex("#561F0F"),
                PrimaryContainer = Hex("#723523"),
                OnPrimaryContainer = Hex("#FFDBD1"),
                Secondary = Hex("#E7BDB2"),
                SecondaryContainer = Hex("#5D4037"),
                OnSecondaryContainer = Hex("#FFDBD1"),
                Tertiary = Hex("#D8C58D"),
                TertiaryContainer = Hex("#534619"),
                OnTertiaryContainer = Hex("#F5E1A7")
            };
        }

        private static M3Palette CoralLight()
        {
            return new M3Palette
            {
                Key = "coral",
                Surface = Hex("#FFF8F6"),
                SurfaceLow = Hex("#FFF1ED"),
                SurfaceContainer = Hex("#FCEAE5"),
                SurfaceHigh = Hex("#F7E4DF"),
                SurfaceHighest = Hex("#F1DFDA"),
                OnSurface = Hex("#231917"),
                OnSurfaceVariant = Hex("#53433F"),
                OutlineVariant = Hex("#D8C2BC"),
                Primary = Hex("#8F4C38"),
                OnPrimary = Hex("#FFFFFF"),
                PrimaryContainer = Hex("#FFDBD1"),
                OnPrimaryContainer = Hex("#3A0B01"),
                Secondary = Hex("#77574E"),
                SecondaryContainer = Hex("#FFDBD1"),
                OnSecondaryContainer = Hex("#2C150F"),
                Tertiary = Hex("#6C5D2F"),
                TertiaryContainer = Hex("#F5E1A7"),
                OnTertiaryContainer = Hex("#231B00")
            };
        }

        private static M3Palette GreenDark()
        {
            return new M3Palette
            {
                Key = "green",
                Surface = Hex("#11140E"),
                SurfaceLow = Hex("#1A1D16"),
                SurfaceContainer = Hex("#1E211A"),
                SurfaceHigh = Hex("#282B24"),
                SurfaceHighest = Hex("#33362F"),
                OnSurface = Hex("#E2E3D8"),
                OnSurfaceVariant = Hex("#C4C8BA"),
                OutlineVariant = Hex("#44483D"),
                Primary = Hex("#B1D18A"),
                OnPrimary = Hex("#1F3701"),
                PrimaryContainer = Hex("#354E16"),
                OnPrimaryContainer = Hex("#CDEDA3"),
                Secondary = Hex("#BFCBAD"),
                SecondaryContainer = Hex("#404A33"),
                OnSecondaryContainer = Hex("#DCE7C8"),
                Tertiary = Hex("#A0D0CB"),
                TertiaryContainer = Hex("#1F4E4B"),
                OnTertiaryContainer = Hex("#BCECE7")
            };
        }

        private static M3Palette GreenLight()
        {
            return new M3Palette
            {
                Key = "green",
                Surface = Hex("#F9FAEF"),
                SurfaceLow = Hex("#F3F4E9"),
                SurfaceContainer = Hex("#EEEFE3"),
                SurfaceHigh = Hex("#E8E9DE"),
                SurfaceHighest = Hex("#E2E3D8"),
                OnSurface = Hex("#1A1C16"),
                OnSurfaceVariant = Hex("#44483D"),
                OutlineVariant = Hex("#C4C8BA"),
                Primary = Hex("#4C662B"),
                OnPrimary = Hex("#FFFFFF"),
                PrimaryContainer = Hex("#CDEDA3"),
                OnPrimaryContainer = Hex("#102000"),
                Secondary = Hex("#586249"),
                SecondaryContainer = Hex("#DCE7C8"),
                OnSecondaryContainer = Hex("#151E0B"),
                Tertiary = Hex("#386663"),
                TertiaryContainer = Hex("#BCECE7"),
                OnTertiaryContainer = Hex("#00201E")
            };
        }
    }
}
