package com.chenjin.etchedplus;

import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static com.chenjin.etchedplus.EtchLayout.*;

public final class PhaseEightCheck {
    private static void lookup() {
        var request=new EtchRules.Lookup<String>("track-a");
        assert request.advance(42) && !request.refreshResult();
        for (String change:List.of("pattern 1","pattern 5","remove label","swap disc","insert label")) {
            assert request.onSetup("track-a"):change;
            assert !request.advance(0) && !request.advance(42):change;
            assert request.refreshResult() && !request.done();
        }
        assert request.advance(73);
        assert !request.onSetup("track-b");
        var next=new EtchRules.Lookup<String>("track-b");
        assert next.advance(0) && !next.refreshResult();
        request.finish("resolved-a");
        assert request.onSetup("track-a") && request.done() && request.data().equals("resolved-a");
        assert !next.done() && next.data()==null;
        next.finish(null); // local sounds have no track array
        assert next.done() && next.onSetup("track-b");
    }
    static boolean separate(Rect a,Rect b) {
        return a.x()+a.w()<=b.x() || b.x()+b.w()<=a.x()
                || a.y()+a.h()<=b.y() || b.y()+b.h()<=a.y();
    }

    public static void main(String[] args) throws Exception {
        lookup();
        assert focusUrl(true,false,true);
        assert !focusUrl(true,true,true);
        for (boolean editable:List.of(true,false)) {
            assert !focusUrl(true,editable,false);
            assert focusUrl(false,editable,false);
        }
        for (boolean disc:List.of(true,false)) for (boolean label:List.of(true,false))
            for (boolean result:List.of(true,false)) {
                String hint=reason(true,disc,label,true,result);
                assert hint.equals(!disc?"disc":!label?"label":!result?"pending":"button");
                assert displayStage(EtchRules.Stage.READY,hint)==(disc && label && result
                        ? EtchRules.Stage.READY : EtchRules.Stage.IDLE);
                assert displayStage(EtchRules.Stage.DOWNLOADING,hint)==EtchRules.Stage.DOWNLOADING;
            }
        var rects=new ArrayList<>(List.of(URL,UPLOAD,ETCH,STRIP,new Rect(44,43,16,16),new Rect(62,43,16,16)));
        for (int i=0;i<6;i++) rects.add(pattern(i));
        for (Rect a:rects) {
            assert a.x()>=0 && a.y()>=0 && a.x()+a.w()<=176 && a.y()+a.h()<=180;
            for (Rect b:rects) if (a!=b) assert separate(a,b):a+" "+b;
        }
        assert ETCH.x()<=83 && ETCH.y()<=43 && ETCH.x()+ETCH.w()>=133 && ETCH.y()+ETCH.h()>=60;
        for (int i=-1;i<40;i++) {
            assert hidden(true,true,i)==(i==2);
            assert !hidden(false,true,i) && !hidden(true,false,i) && !hidden(false,false,i);
        }
        assert reason(false,false,false,false,false).equals("link");
        assert reason(true,false,true,true,true).equals("disc");
        assert reason(true,true,false,true,true).equals("label");
        assert reason(true,true,true,false,true).equals("pending");
        assert reason(true,true,true,true,false).equals("pending");
        assert reason(true,true,true,true,true).equals("button");
        assert scale(128,64)==.5f && scale(0,64)==1 && scale(16,32)==1;
        Path assets=Path.of("src/main/resources/assets/etched_plus");
        for (String lang:List.of("en_us","zh_tw","zh_cn")) {
            var dict=JsonParser.parseString(Files.readString(assets.resolve("lang/"+lang+".json"))).getAsJsonObject();
            for (String key:List.of("pressing","etching","pump","durability","url")) {
                String value=dict.get("jei.etched_plus."+key).getAsString();
                assert !value.isBlank();
                assert value.split("%s",-1).length==(key.equals("pump")?4:1);
            }
            for (String k:List.of("button","link","disc","label","pending","ready","failed","idle",
                    "resolving","queued","uploading","downloading","verifying")) {
                var line=dict.get("etched_plus.etch."+k).getAsString().replace("%s","999").replace("%%","%");
                assert !line.isBlank();
                int width=line.codePoints().map(ch->ch<128?7:10).sum();
                int space=k.equals("button")?32:64;
                for (int gui=1;gui<=4;gui++) assert width*scale(width,space)*gui<=space*gui+.001;
            }
        }
        var sheet=ImageIO.read(assets.resolve("textures/gui/etching.png").toFile());
        for (int x=0;x<54;x++) for (int y=0;y<72;y++) assert sheet.getRGB(x,y)>>>24==255;
        System.out.println("Phase eight layout, result, readiness, sprites and localized text passed");
    }
}
