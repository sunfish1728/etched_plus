package com.chenjin.etchedplus;

public final class EtchLayout {
    private EtchLayout() {}
    public record Rect(int x,int y,int w,int h) {}
    public static final Rect URL=new Rect(11,25,136,16), UPLOAD=new Rect(149,22,16,16),
            ETCH=new Rect(80,42,54,18), STRIP=new Rect(44,64,88,16), LIBRARY=new Rect(120,4,14,14);
    public static Rect pattern(int i) { return new Rect(i<3?18:144,41+i%3*14,14,14); }

    public static boolean hidden(boolean enabled,boolean etchingMenu,int index) {
        return enabled && etchingMenu && index==2;
    }

    public static boolean focusUrl(boolean enabled,boolean original,boolean firstUpdate) {
        return !enabled || (!original && firstUpdate);
    }

    public static EtchRules.Stage displayStage(EtchRules.Stage stage,String hint) {
        return stage==EtchRules.Stage.READY && !hint.equals("button") ? EtchRules.Stage.IDLE : stage;
    }

    public static String reason(boolean link,boolean disc,boolean label,boolean ready,boolean result) {
        if (!link) return "link";
        if (!disc) return "disc";
        if (!label) return "label";
        return ready && result ? "button" : "pending";
    }

    public static float scale(int width,int available) {
        return Math.min(1f,Math.max(0,available)/(float)Math.max(1,width));
    }
}
