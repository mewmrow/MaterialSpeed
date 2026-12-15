package dev.materialspeed.app;

import android.graphics.Color;

public final class M3Palette {
    public final String key;
    public final int surface, surfaceLow, surfaceContainer, surfaceHigh, surfaceHighest;
    public final int onSurface, onSurfaceVariant, outlineVariant;
    public final int primary, onPrimary, primaryContainer, onPrimaryContainer;
    public final int secondary, secondaryContainer, onSecondaryContainer;
    public final int tertiary, tertiaryContainer, onTertiaryContainer;

    private M3Palette(String key,
                      String surface, String surfaceLow, String surfaceContainer, String surfaceHigh, String surfaceHighest,
                      String onSurface, String onSurfaceVariant, String outlineVariant,
                      String primary, String onPrimary, String primaryContainer, String onPrimaryContainer,
                      String secondary, String secondaryContainer, String onSecondaryContainer,
                      String tertiary, String tertiaryContainer, String onTertiaryContainer) {
        this.key = key;
        this.surface = Color.parseColor(surface);
        this.surfaceLow = Color.parseColor(surfaceLow);
        this.surfaceContainer = Color.parseColor(surfaceContainer);
        this.surfaceHigh = Color.parseColor(surfaceHigh);
        this.surfaceHighest = Color.parseColor(surfaceHighest);
        this.onSurface = Color.parseColor(onSurface);
        this.onSurfaceVariant = Color.parseColor(onSurfaceVariant);
        this.outlineVariant = Color.parseColor(outlineVariant);
        this.primary = Color.parseColor(primary);
        this.onPrimary = Color.parseColor(onPrimary);
        this.primaryContainer = Color.parseColor(primaryContainer);
        this.onPrimaryContainer = Color.parseColor(onPrimaryContainer);
        this.secondary = Color.parseColor(secondary);
        this.secondaryContainer = Color.parseColor(secondaryContainer);
        this.onSecondaryContainer = Color.parseColor(onSecondaryContainer);
        this.tertiary = Color.parseColor(tertiary);
        this.tertiaryContainer = Color.parseColor(tertiaryContainer);
        this.onTertiaryContainer = Color.parseColor(onTertiaryContainer);
    }

    public static M3Palette get(String key, boolean dark) {
        if ("blue".equals(key)) {
            return dark
                ? new M3Palette("blue", "#111318","#191C20","#1D2024","#282A2F","#33353A","#E2E2E9","#C4C6D0","#44474E","#AAC7FF","#0A305F","#284777","#D6E3FF","#BEC6DC","#3E4759","#DAE2F9","#DDBCE0","#573E5C","#FAD8FD")
                : new M3Palette("blue", "#F9F9FF","#F3F3FA","#EDEDF4","#E7E8EE","#E2E2E9","#191C20","#44474E","#C4C6D0","#415F91","#FFFFFF","#D6E3FF","#001B3E","#565F71","#DAE2F9","#131C2B","#705575","#FAD8FD","#28132E");
        }
        if ("teal".equals(key)) {
            return dark
                ? new M3Palette("teal", "#0E1415","#171D1E","#1B2122","#252B2C","#303637","#DEE3E5","#BFC8CA","#3F484A","#82D3E0","#00363D","#004F58","#9EEFFD","#B1CBD0","#334B4F","#CDE7EC","#BCC5EB","#3C4665","#DBE1FF")
                : new M3Palette("teal", "#F5FAFB","#EFF5F6","#E9EFF0","#E3E9EA","#DEE3E5","#171D1E","#3F484A","#BFC8CA","#006874","#FFFFFF","#9EEFFD","#001F24","#4A6267","#CDE7EC","#051F23","#525E7D","#DBE1FF","#0E1B37");
        }
        if ("coral".equals(key)) {
            return dark
                ? new M3Palette("coral", "#1A110F","#231917","#271D1B","#322825","#3D322F","#F1DFDA","#D8C2BC","#53433F","#FFB5A0","#561F0F","#723523","#FFDBD1","#E7BDB2","#5D4037","#FFDBD1","#D8C58D","#534619","#F5E1A7")
                : new M3Palette("coral", "#FFF8F6","#FFF1ED","#FCEAE5","#F7E4DF","#F1DFDA","#231917","#53433F","#D8C2BC","#8F4C38","#FFFFFF","#FFDBD1","#3A0B01","#77574E","#FFDBD1","#2C150F","#6C5D2F","#F5E1A7","#231B00");
        }
        if ("green".equals(key)) {
            return dark
                ? new M3Palette("green", "#11140E","#1A1D16","#1E211A","#282B24","#33362F","#E2E3D8","#C4C8BA","#44483D","#B1D18A","#1F3701","#354E16","#CDEDA3","#BFCBAD","#404A33","#DCE7C8","#A0D0CB","#1F4E4B","#BCECE7")
                : new M3Palette("green", "#F9FAEF","#F3F4E9","#EEEFE3","#E8E9DE","#E2E3D8","#1A1C16","#44483D","#C4C8BA","#4C662B","#FFFFFF","#CDEDA3","#102000","#586249","#DCE7C8","#151E0B","#386663","#BCECE7","#00201E");
        }
        return dark
            ? new M3Palette("violet", "#141218","#1D1B20","#211F26","#2B2930","#36343B","#E6E0E9","#CAC4D0","#49454F","#D0BCFF","#381E72","#4F378B","#EADDFF","#CCC2DC","#4A4458","#E8DEF8","#EFB8C8","#633B48","#FFD8E4")
            : new M3Palette("violet", "#FEF7FF","#F7F2FA","#F3EDF7","#ECE6F0","#E6E0E9","#1D1B20","#49454F","#CAC4D0","#6750A4","#FFFFFF","#EADDFF","#21005D","#625B71","#E8DEF8","#1D192B","#7D5260","#FFD8E4","#31111D");
    }
}
