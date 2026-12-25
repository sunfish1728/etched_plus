package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.EtchLayout;
import com.chenjin.etchedplus.EtchLayout.Rect;
import com.chenjin.etchedplus.client.LibraryLayout.View;
import com.chenjin.etchedplus.client.SongLibrary.*;
import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static com.chenjin.etchedplus.client.LibraryLayout.*;

/** Song library: nothing overlaps, list states, paging, text rules, lang keys and atlas. No game launch. */
public final class LibraryCheck {
    private static void apart(List<Rect> rects,int w,int h) {
        for (Rect a:rects) {
            assert a.x()>=0 && a.y()>=0 && a.x()+a.w()<=w && a.y()+a.h()<=h:a;
            for (Rect b:rects) assert a==b || a.x()+a.w()<=b.x() || b.x()+b.w()<=a.x()
                    || a.y()+a.h()<=b.y() || b.y()+b.h()<=a.y():a+" "+b;
        }
    }

    public static void main(String[] args) throws Exception {
        assert W<=320 && H<=240; // smallest scaled window
        apart(List.of(TITLE,CLOSE,SEARCH,ALL,MINE,LIST,COUNT,PREV,PAGE,NEXT),W,H);
        var rows=new ArrayList<Rect>();
        for (int i=0;i<ROWS;i++) {
            Rect r=row(i);
            rows.add(r);
            assert r.x()>LIST.x() && r.y()>LIST.y() && r.x()+r.w()<LIST.x()+LIST.w() && r.y()+r.h()<LIST.y()+LIST.h();
        }
        apart(rows,W,H);

        // Entry button against everything in the etching window: title, controls, patterns, slots, inventory.
        var etching=new ArrayList<>(List.of(EtchLayout.LIBRARY,EtchPanel.TOOLS,EtchLayout.URL,EtchLayout.UPLOAD,EtchLayout.ETCH,
                EtchLayout.STRIP,new Rect(8,6,110,9),new Rect(44,43,16,16),new Rect(62,43,16,16),new Rect(7,84,162,82)));
        for (int i=0;i<6;i++) etching.add(EtchLayout.pattern(i));
        apart(etching,176,180);
        apart(List.of(new Rect(RadioPanel.LIBRARY_X,RadioPanel.TOOLS_Y,14,14),new Rect(RadioPanel.TOOLS_X,RadioPanel.TOOLS_Y,35,14),
                new Rect(7,17,144,16),new Rect(RadioPanel.UPLOAD_X,RadioPanel.UPLOAD_Y,16,16),new Rect(8,6,110,9),
                new Rect(RadioPanel.STRIP_X,RadioPanel.STRIP_Y,RadioPanel.STRIP_W,RadioPanel.STRIP_H)),176,RadioPanel.H);

        for (Scope scope:Scope.values()) for (String q:List.of("","  ","abc")) for (boolean songs:List.of(true,false)) {
            assert view(State.UNAVAILABLE,songs,q,scope)==View.OLD;
            assert view(State.DISABLED,songs,q,scope)==View.DISABLED;
            assert view(State.FAILED,songs,q,scope)==View.FAILED;
            assert view(State.LOADING,songs,q,scope)==(songs?View.ROWS:View.LOADING);
            assert view(State.READY,songs,q,scope)==(songs?View.ROWS:!q.isBlank()?View.NO_MATCH:scope==Scope.MINE?View.EMPTY_MINE:View.EMPTY);
        }
        assert turn(0,-1,5)==0 && turn(0,1,5)==1 && turn(4,1,5)==4 && turn(9,-1,5)==4 && turn(0,1,0)==0 && turn(0,1,1)==0;
        assert length(-1).equals("--:--") && length(0).equals("0:00") && length(65).equals("1:05")
                && length(3599).equals("59:59") && length(3723).equals("1:02:03");
        assert clean(null).isEmpty() && clean(" a\nb\u00a7kc\u00a7").equals("a bc");
        var one=List.of(new Song("u","t","a",1,Kind.UPLOAD,false));
        assert song(one,0)!=null && song(one,1)==null && song(Collections.nCopies(20,one.get(0)),ROWS)==null;

        Path assets=Path.of("src/main/resources/assets/etched_plus");
        Set<String> keys=null;
        for (String lang:List.of("en_us","zh_tw","zh_cn")) {
            var dict=JsonParser.parseString(Files.readString(assets.resolve("lang/"+lang+".json"))).getAsJsonObject();
            var mine=new TreeSet<String>();
            for (String k:dict.keySet()) if (k.startsWith("etched_plus.library.ui.")) {
                assert !dict.get(k).getAsString().isBlank();
                mine.add(k+"/"+dict.get(k).getAsString().split("%s",-1).length);
            }
            if (keys==null) keys=mine;
            assert mine.equals(keys):lang;
            for (View v:View.values()) if (v!=View.ROWS) assert dict.has("etched_plus.library.ui.view."+v.name().toLowerCase(Locale.ROOT)):v;
            for (Kind k:Kind.values()) assert dict.has("etched_plus.library.ui.kind."+k.name().toLowerCase(Locale.ROOT)):k;
        }
        var image=ImageIO.read(assets.resolve("textures/gui/library.png").toFile());
        assert image.getWidth()==256 && image.getHeight()==256;
        for (int x:new int[]{7,21,35,55,69,83,97,111,125,142,154,166}) assert image.getRGB(x,222)>>>24==255:x;
        System.out.println("Library check passed");
    }
}
