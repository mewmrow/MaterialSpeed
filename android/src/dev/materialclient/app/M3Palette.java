package dev.materialclient.app;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;

public final class M3Palette {
    public final String key;
    public final boolean dark;
    public final int surface, surfaceLow, surfaceContainer, surfaceHigh, surfaceHighest;
    public final int onSurface, onSurfaceVariant, outlineVariant;
    public final int primary, onPrimary, primaryContainer, onPrimaryContainer;
    public final int secondary, secondaryContainer, onSecondaryContainer;
    public final int tertiary, tertiaryContainer, onTertiaryContainer;

    private M3Palette(String key, boolean dark,
                      int surface, int surfaceLow, int surfaceContainer, int surfaceHigh, int surfaceHighest,
                      int onSurface, int onSurfaceVariant, int outlineVariant,
                      int primary, int onPrimary, int primaryContainer, int onPrimaryContainer,
                      int secondary, int secondaryContainer, int onSecondaryContainer,
                      int tertiary, int tertiaryContainer, int onTertiaryContainer) {
        this.key = key;
        this.dark = dark;
        this.surface = surface;
        this.surfaceLow = surfaceLow;
        this.surfaceContainer = surfaceContainer;
        this.surfaceHigh = surfaceHigh;
        this.surfaceHighest = surfaceHighest;
        this.onSurface = onSurface;
        this.onSurfaceVariant = onSurfaceVariant;
        this.outlineVariant = outlineVariant;
        this.primary = primary;
        this.onPrimary = onPrimary;
        this.primaryContainer = primaryContainer;
        this.onPrimaryContainer = onPrimaryContainer;
        this.secondary = secondary;
        this.secondaryContainer = secondaryContainer;
        this.onSecondaryContainer = onSecondaryContainer;
        this.tertiary = tertiary;
        this.tertiaryContainer = tertiaryContainer;
        this.onTertiaryContainer = onTertiaryContainer;
    }

    private static M3Palette fromHex(String key, boolean dark,
                                     String surface, String surfaceLow, String surfaceContainer, String surfaceHigh, String surfaceHighest,
                                     String onSurface, String onSurfaceVariant, String outlineVariant,
                                     String primary, String onPrimary, String primaryContainer, String onPrimaryContainer,
                                     String secondary, String secondaryContainer, String onSecondaryContainer,
                                     String tertiary, String tertiaryContainer, String onTertiaryContainer) {
        return new M3Palette(key, dark,
            Color.parseColor(surface), Color.parseColor(surfaceLow), Color.parseColor(surfaceContainer),
            Color.parseColor(surfaceHigh), Color.parseColor(surfaceHighest),
            Color.parseColor(onSurface), Color.parseColor(onSurfaceVariant), Color.parseColor(outlineVariant),
            Color.parseColor(primary), Color.parseColor(onPrimary), Color.parseColor(primaryContainer), Color.parseColor(onPrimaryContainer),
            Color.parseColor(secondary), Color.parseColor(secondaryContainer), Color.parseColor(onSecondaryContainer),
            Color.parseColor(tertiary), Color.parseColor(tertiaryContainer), Color.parseColor(onTertiaryContainer));
    }

    public int linkAccent(int idx) {
        switch (idx % 4) {
            case 0: return primary;
            case 1: return tertiary;
            case 2: return secondary;
            default: return blend(primary, tertiary, 0.5f);
        }
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    public static int blend(int c1, int c2, float t) {
        if (t <= 0f) return c1;
        if (t >= 1f) return c2;
        int a = (int) (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * t);
        int r = (int) (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t);
        int g = (int) (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t);
        int b = (int) (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t);
        return Color.argb(a, r, g, b);
    }

    public static boolean supportsDynamic() {
        return Build.VERSION.SDK_INT >= 31;
    }

    public static M3Palette resolve(Context ctx, String key, boolean dark) {
        if ("dynamic".equals(key) && ctx != null && Build.VERSION.SDK_INT >= 31) {
            M3Palette dyn = fromSystemDynamic(ctx, dark);
            if (dyn != null) return dyn;
        }
        return getStatic(key, dark);
    }

    private static M3Palette fromSystemDynamic(Context ctx, boolean dark) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                if (dark) {
                    return new M3Palette("dynamic", true,
                        ctx.getColor(android.R.color.system_surface_dark),
                        ctx.getColor(android.R.color.system_surface_container_low_dark),
                        ctx.getColor(android.R.color.system_surface_container_dark),
                        ctx.getColor(android.R.color.system_surface_container_high_dark),
                        ctx.getColor(android.R.color.system_surface_container_highest_dark),
                        ctx.getColor(android.R.color.system_on_surface_dark),
                        ctx.getColor(android.R.color.system_on_surface_variant_dark),
                        ctx.getColor(android.R.color.system_outline_variant_dark),
                        ctx.getColor(android.R.color.system_primary_dark),
                        ctx.getColor(android.R.color.system_on_primary_dark),
                        ctx.getColor(android.R.color.system_primary_container_dark),
                        ctx.getColor(android.R.color.system_on_primary_container_dark),
                        ctx.getColor(android.R.color.system_secondary_dark),
                        ctx.getColor(android.R.color.system_secondary_container_dark),
                        ctx.getColor(android.R.color.system_on_secondary_container_dark),
                        ctx.getColor(android.R.color.system_tertiary_dark),
                        ctx.getColor(android.R.color.system_tertiary_container_dark),
                        ctx.getColor(android.R.color.system_on_tertiary_container_dark));
                } else {
                    return new M3Palette("dynamic", false,
                        ctx.getColor(android.R.color.system_surface_light),
                        ctx.getColor(android.R.color.system_surface_container_low_light),
                        ctx.getColor(android.R.color.system_surface_container_light),
                        ctx.getColor(android.R.color.system_surface_container_high_light),
                        ctx.getColor(android.R.color.system_surface_container_highest_light),
                        ctx.getColor(android.R.color.system_on_surface_light),
                        ctx.getColor(android.R.color.system_on_surface_variant_light),
                        ctx.getColor(android.R.color.system_outline_variant_light),
                        ctx.getColor(android.R.color.system_primary_light),
                        ctx.getColor(android.R.color.system_on_primary_light),
                        ctx.getColor(android.R.color.system_primary_container_light),
                        ctx.getColor(android.R.color.system_on_primary_container_light),
                        ctx.getColor(android.R.color.system_secondary_light),
                        ctx.getColor(android.R.color.system_secondary_container_light),
                        ctx.getColor(android.R.color.system_on_secondary_container_light),
                        ctx.getColor(android.R.color.system_tertiary_light),
                        ctx.getColor(android.R.color.system_tertiary_container_light),
                        ctx.getColor(android.R.color.system_on_tertiary_container_light));
                }
            }
            // Android 12 - 13 (API 31 - 33) Monet tonal palettes
            int n10 = ctx.getColor(android.R.color.system_neutral1_10);
            int n50 = ctx.getColor(android.R.color.system_neutral1_50);
            int n100 = ctx.getColor(android.R.color.system_neutral1_100);
            int n800 = ctx.getColor(android.R.color.system_neutral1_800);
            int n900 = ctx.getColor(android.R.color.system_neutral1_900);
            int n1000 = ctx.getColor(android.R.color.system_neutral1_1000);
            int nv200 = ctx.getColor(android.R.color.system_neutral2_200);
            int nv700 = ctx.getColor(android.R.color.system_neutral2_700);
            if (dark) {
                int surf = blend(n900, n1000, 0.35f);
                int low = n900;
                int cont = blend(n900, n800, 0.28f);
                int high = blend(n900, n800, 0.58f);
                int highest = n800;
                return new M3Palette("dynamic", true,
                    surf, low, cont, high, highest,
                    n100, nv200, nv700,
                    ctx.getColor(android.R.color.system_accent1_200),
                    ctx.getColor(android.R.color.system_accent1_800),
                    ctx.getColor(android.R.color.system_accent1_700),
                    ctx.getColor(android.R.color.system_accent1_100),
                    ctx.getColor(android.R.color.system_accent2_200),
                    ctx.getColor(android.R.color.system_accent2_700),
                    ctx.getColor(android.R.color.system_accent2_100),
                    ctx.getColor(android.R.color.system_accent3_200),
                    ctx.getColor(android.R.color.system_accent3_700),
                    ctx.getColor(android.R.color.system_accent3_100));
            } else {
                int surf = n10;
                int low = blend(n10, n50, 0.45f);
                int cont = n50;
                int high = blend(n50, n100, 0.55f);
                int highest = n100;
                return new M3Palette("dynamic", false,
                    surf, low, cont, high, highest,
                    n900, nv700, nv200,
                    ctx.getColor(android.R.color.system_accent1_600),
                    Color.WHITE,
                    ctx.getColor(android.R.color.system_accent1_100),
                    ctx.getColor(android.R.color.system_accent1_900),
                    ctx.getColor(android.R.color.system_accent2_600),
                    ctx.getColor(android.R.color.system_accent2_100),
                    ctx.getColor(android.R.color.system_accent2_900),
                    ctx.getColor(android.R.color.system_accent3_600),
                    ctx.getColor(android.R.color.system_accent3_100),
                    ctx.getColor(android.R.color.system_accent3_900));
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static M3Palette getStatic(String key, boolean dark) {
        if ("blue".equals(key)) {
            return dark
                ? fromHex("blue", true, "#111318","#191C20","#1D2024","#282A2F","#33353A","#E2E2E9","#C4C6D0","#44474E","#AAC7FF","#0A305F","#284777","#D6E3FF","#BEC6DC","#3E4759","#DAE2F9","#DDBCE0","#573E5C","#FAD8FD")
                : fromHex("blue", false, "#F9F9FF","#F3F3FA","#EDEDF4","#E7E8EE","#E2E2E9","#191C20","#44474E","#C4C6D0","#415F91","#FFFFFF","#D6E3FF","#001B3E","#565F71","#DAE2F9","#131C2B","#705575","#FAD8FD","#28132E");
        }
        if ("teal".equals(key)) {
            return dark
                ? fromHex("teal", true, "#0E1415","#171D1E","#1B2122","#252B2C","#303637","#DEE3E5","#BFC8CA","#3F484A","#82D3E0","#00363D","#004F58","#9EEFFD","#B1CBD0","#334B4F","#CDE7EC","#BCC5EB","#3C4665","#DBE1FF")
                : fromHex("teal", false, "#F5FAFB","#EFF5F6","#E9EFF0","#E3E9EA","#DEE3E5","#171D1E","#3F484A","#BFC8CA","#006874","#FFFFFF","#9EEFFD","#001F24","#4A6267","#CDE7EC","#051F23","#525E7D","#DBE1FF","#0E1B37");
        }
        if ("coral".equals(key)) {
            return dark
                ? fromHex("coral", true, "#1A110F","#231917","#271D1B","#322825","#3D322F","#F1DFDA","#D8C2BC","#53433F","#FFB5A0","#561F0F","#723523","#FFDBD1","#E7BDB2","#5D4037","#FFDBD1","#D8C58D","#534619","#F5E1A7")
                : fromHex("coral", false, "#FFF8F6","#FFF1ED","#FCEAE5","#F7E4DF","#F1DFDA","#231917","#53433F","#D8C2BC","#8F4C38","#FFFFFF","#FFDBD1","#3A0B01","#77574E","#FFDBD1","#2C150F","#6C5D2F","#F5E1A7","#231B00");
        }
        if ("green".equals(key)) {
            return dark
                ? fromHex("green", true, "#11140E","#1A1D16","#1E211A","#282B24","#33362F","#E2E3D8","#C4C8BA","#44483D","#B1D18A","#1F3701","#354E16","#CDEDA3","#BFCBAD","#404A33","#DCE7C8","#A0D0CB","#1F4E4B","#BCECE7")
                : fromHex("green", false, "#F9FAEF","#F3F4E9","#EEEFE3","#E8E9DE","#E2E3D8","#1A1C16","#44483D","#C4C8BA","#4C662B","#FFFFFF","#CDEDA3","#102000","#586249","#DCE7C8","#151E0B","#386663","#BCECE7","#00201E");
        }
        return dark
            ? fromHex("violet", true, "#141218","#1D1B20","#211F26","#2B2930","#36343B","#E6E0E9","#CAC4D0","#49454F","#D0BCFF","#381E72","#4F378B","#EADDFF","#CCC2DC","#4A4458","#E8DEF8","#EFB8C8","#633B48","#FFD8E4")
            : fromHex("violet", false, "#FEF7FF","#F7F2FA","#F3EDF7","#ECE6F0","#E6E0E9","#1D1B20","#49454F","#CAC4D0","#6750A4","#FFFFFF","#EADDFF","#21005D","#625B71","#E8DEF8","#1D192B","#7D5260","#FFD8E4","#31111D");
    }
}
