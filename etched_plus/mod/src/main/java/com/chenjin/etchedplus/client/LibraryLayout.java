package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.EtchLayout.Rect;
import com.chenjin.etchedplus.client.SongLibrary.*;
import java.util.List;
import java.util.Locale;

/** Geometry and text/paging rules of {@link LibraryScreen}, free of Minecraft classes. Rects are relative to the panel. */
final class LibraryLayout {
    private LibraryLayout() {}
    static final int W=212,H=214,ROWS=SongLibrary.PAGE_SIZE,ROW_H=19,DEBOUNCE_MS=300,MAX_QUERY=64;
    static final Rect TITLE=new Rect(8,6,184,9),CLOSE=new Rect(196,4,12,12),
            SEARCH=new Rect(7,18,120,16),ALL=new Rect(129,18,38,16),MINE=new Rect(167,18,38,16),
            LIST=new Rect(7,37,198,154),COUNT=new Rect(8,195,108,14),
            PREV=new Rect(118,195,14,14),PAGE=new Rect(133,195,57,14),NEXT=new Rect(191,195,14,14);
    static Rect row(int i) { return new Rect(LIST.x()+1,LIST.y()+1+i*ROW_H,LIST.w()-2,ROW_H); }

    /** What the list area shows. */
    enum View { ROWS, LOADING, EMPTY, EMPTY_MINE, NO_MATCH, FAILED, DISABLED, OLD }

    static View view(State state,boolean songs,String query,Scope scope) {
        return switch (state) {
            case UNAVAILABLE -> View.OLD;
            case DISABLED -> View.DISABLED;
            case FAILED -> View.FAILED;
            case LOADING -> songs?View.ROWS:View.LOADING;
            case READY -> songs?View.ROWS:!query.isBlank()?View.NO_MATCH:scope==Scope.MINE?View.EMPTY_MINE:View.EMPTY;
        };
    }

    /** Page after moving by delta, kept inside 0..pages-1. */
    static int turn(int page,int delta,int pages) { return Math.max(0,Math.min(Math.max(0,pages-1),page+delta)); }

    static String length(int seconds) {
        if (seconds<0) return "--:--";
        return seconds<3600?String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60)
                :String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);
    }

    /** Song names come from the internet: one line, no colour codes. */
    static String clean(String s) {
        if (s==null) return "";
        var out=new StringBuilder(s.length());
        for (int i=0;i<s.length();i++) {
            char c=s.charAt(i);
            if (c=='\u00a7') i++;
            else out.append(Character.isISOControl(c)?' ':c);
        }
        return out.toString().strip();
    }

    static Song song(List<Song> songs,int i) { return i<Math.min(ROWS,songs.size())?songs.get(i):null; }
}
