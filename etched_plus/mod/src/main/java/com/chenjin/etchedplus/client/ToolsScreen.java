package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.client.ToolStatus.*;
import com.chenjin.etchedplus.client.SourceStatus.Health;
import com.chenjin.etchedplus.client.SourceStatus.Source;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Gear panel with two pages (download tools, audio sources), pushed as a Forge GUI layer above the etching table (the menu stays open). */
public final class ToolsScreen extends Screen {
    static final ResourceLocation TEX=new ResourceLocation("etched_plus","textures/gui/tools.png");
    static final int W=176,H=150,ROW_X=7,ROW1_Y=17,ROW2_Y=42,ROW_W=162,ROW_H=24;
    static final ResourceLocation SOURCES_TEX=new ResourceLocation("etched_plus","textures/gui/sources.png");
    static final int TAB_W=80,TAB_H=16,GROUP1_Y=17,GROUP2_Y=60,GROUP_H=42,LINE_H=21,NOTE_Y=104;
    private final Map<AbstractWidget,String> tips=new HashMap<>();
    private Button check,ytdlp,runtime,folder,back;
    private Close close;
    private int left,top,ticks;
    private final List<Row> rows=new ArrayList<>();
    private long beforeRecheck;
    private Button recheck;
    private boolean sources;
    private SourceStatus.Snapshot seen;
    private Source wanted;
    private boolean waiting,wantedOn;
    private long seenAt,waitUntil,ignoredUntil;

    public ToolsScreen() { super(ui("title")); }

    static MutableComponent ui(String key,Object... args) { return Component.translatable("etched_plus.tools.ui."+key,args); }

    static MutableComponent src(String key,Object... args) { return Component.translatable("etched_plus.sources.ui."+key,args); }

    public static void open() {
        ToolStatus.request();
        Minecraft.getInstance().pushGuiLayer(new ToolsScreen());
    }

    @Override protected void init() {
        left=(width-W)/2;
        top=Math.max(TAB_H+2,(height-H)/2);
        tips.clear();
        rows.clear();
        addRenderableWidget(new PageTab(left+4,false));
        addRenderableWidget(new PageTab(left+86,true));
        row(Source.YOUTUBE,null,GROUP1_Y);
        row(Source.YOUTUBE_RELAY,Source.YOUTUBE,GROUP1_Y+LINE_H);
        row(Source.BILIBILI,null,GROUP2_Y);
        row(Source.BILIBILI_DIRECT,Source.BILIBILI,GROUP2_Y+LINE_H);
        recheck=addRenderableWidget(Button.builder(src("recheck"),b->{
            beforeRecheck=SourceStatus.snapshot().accepted();
            SourceStatus.recheck();
            await(null,true);
        }).bounds(left+8,top+129,79,16).build());
        check=addRenderableWidget(Button.builder(ui("check_update"),b->act(Action.CHECK_UPDATE)).bounds(left+8,top+84,79,20).build());
        folder=addRenderableWidget(Button.builder(ui("open_folder"),b->ToolStatus.openBinFolder()).bounds(left+89,top+84,79,20).build());
        ytdlp=addRenderableWidget(Button.builder(ui("redownload_ytdlp"),b->act(Action.REDOWNLOAD_YTDLP)).bounds(left+8,top+106,79,20).build());
        runtime=addRenderableWidget(Button.builder(ui("redownload_runtime"),b->act(Action.REDOWNLOAD_RUNTIME)).bounds(left+89,top+106,79,20).build());
        back=addRenderableWidget(Button.builder(ui("back"),b->onClose()).bounds(left+8,top+129,160,16).build());
        close=addRenderableWidget(new Close(left+W-16,top+4));
        refresh();
    }

    private static void act(Action a) {
        ToolStatus.action(a);
        ToolStatus.request();
    }

    @Override public void tick() {
        if (ticks++%20==0) {
            if (sources) SourceStatus.request();
            else ToolStatus.request();
        }
        refresh();
    }

    static boolean busy(Part p) { return p.state()==State.DOWNLOADING || p.state()==State.CHECKING; }

    private void refresh() {
        var s=ToolStatus.snapshot();
        check.visible=ytdlp.visible=runtime.visible=!sources;
        back.setX(left+(sources?89:8));
        back.setWidth(sources?79:160);
        refreshSources();
        boolean folderShown=!sources && ToolStatus.openFolderAvailable();
        folder.visible=folderShown;
        check.setWidth(folderShown?79:160);
        Component lock=!s.serverSupports()?ui("server_old"):!s.canManage()?ui("no_permission"):null;
        boolean anyBusy=busy(s.ytdlp()) || busy(s.runtime());
        state(check,lock,anyBusy,"check_update.tip");
        state(ytdlp,lock,busy(s.ytdlp()),"redownload_ytdlp.tip");
        state(runtime,lock,busy(s.runtime()),"redownload_runtime.tip");
        if (lock==null && s.runtime().state()==State.DISABLED) tip(runtime,false,ui("runtime_disabled"));
        tip(folder,true,ui("open_folder.tip"));
    }

    private void state(Button b,Component lock,boolean busy,String tipKey) {
        if (lock!=null) tip(b,false,lock);
        else if (busy) tip(b,false,ui("busy"));
        else tip(b,true,ui(tipKey));
    }

    private void tip(AbstractWidget b,boolean active,Component text) {
        b.active=active;
        tip(b,active,text,text);
    }

    private void tip(AbstractWidget b,boolean active,Component text,Component narration) {
        b.active=active;
        String key=text.getString();
        if (!key.equals(tips.put(b,key))) b.setTooltip(Tooltip.create(text,narration));
    }

    // ---- Sources page ----

    private void row(Source source,Source parent,int y) { rows.add(addRenderableWidget(new Row(source,parent,left+ROW_X,top+y))); }

    private void page(boolean toSources) {
        if (sources==toSources) return;
        sources=toSources;
        if (sources) SourceStatus.request();
        else ToolStatus.request();
        refresh();
    }

    /**
     * After a click: hold the controls until the server's snapshot shows the request took effect, at most 3 s.
     * What is drawn is always the server's state; a request the server dropped (rate limit) ends in a short note.
     */
    private void await(Source source,boolean on) {
        wanted=source;
        wantedOn=on;
        waiting=true;
        waitUntil=Util.getMillis()+3000;
        ignoredUntil=0;
        refresh();
    }

    /** source null = a recheck. */
    private boolean applied(SourceStatus.Snapshot s,Source source,boolean on) {
        if (source!=null) return entry(s,source).enabled()==on;
        return s.acceptedSince(beforeRecheck);
    }

    private void change(Source source,boolean on) {
        SourceStatus.setEnabled(source,on);
        await(source,on);
    }

    private void confirmRelay() {
        minecraft.pushGuiLayer(new ConfirmScreen(yes->{
            minecraft.popGuiLayer();
            if (yes) change(Source.YOUTUBE_RELAY,true);
        },src("relay.confirm.title"),src("relay.confirm.text"),src("relay.confirm.yes"),src("relay.confirm.no")) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    private void refreshSources() {
        var s=SourceStatus.snapshot();
        long now=Util.getMillis();
        if (s!=seen) {
            seen=s;
            seenAt=now;
        }
        if (waiting) {
            if (applied(s,wanted,wantedOn)) waiting=false;
            else if (now>waitUntil) {
                waiting=false;
                ignoredUntil=now+6000;
            }
        }
        Component lock=!s.serverSupports()?src("server_old"):s.receivedAt()==0?ui("waiting"):!s.canManage()?ui("no_permission"):null;
        if (lock==null && waiting) lock=ui("waiting");
        recheck.visible=sources;
        recheck.setMessage(src(s.checking()?"state.checking":"recheck"));
        tip(recheck,lock==null && !s.checking(),lock!=null?lock:s.checking()?ui("busy"):src("recheck.tip"));
        for (Row row:rows) {
            row.visible=sources && s.serverSupports();
            row.update(s,lock,now);
        }
    }

    private static SourceStatus.Entry entry(SourceStatus.Snapshot s,Source source) {
        for (var e:s.entries()) if (e.source()==source) return e;
        return new SourceStatus.Entry(source,false,Health.UNKNOWN,"","",-1);
    }

    private static Component name(Source source) { return src("name."+source.name().toLowerCase(Locale.ROOT)); }

    private static Component reason(String suffix) {
        if (suffix==null || suffix.isBlank()) return null;
        String key="etched_plus.sources.reason."+suffix;
        return I18n.exists(key)?Component.translatable(key):Component.literal(suffix);
    }

    private Component age(SourceStatus.Entry e,long now) {
        if (e.checkedAgoSeconds()<0) return src("checked.never");
        long minutes=(e.checkedAgoSeconds()+Math.max(0,now-seenAt)/1000)/60;
        return minutes<1?src("checked.now"):minutes<60?src("checked.minutes",minutes)
                :minutes<2880?src("checked.hours",minutes/60):src("checked.days",minutes/1440);
    }

    private void renderSources(GuiGraphics g) {
        g.blit(SOURCES_TEX,left,top,0,0,W,H);
        g.drawString(font,ellipsize(font,src("title").getString(),W-28),left+8,top+6,0x404040,false);
        var s=SourceStatus.snapshot();
        if (!s.serverSupports()) {
            var lines=font.split(src("server_old"),W-24);
            int y=top+68-lines.size()*5;
            g.blit(TEX,left+W/2-4,y-13,32,176,9,9);
            for (var line:lines) {
                g.drawString(font,line,left+(W-font.width(line))/2,y,0x8b2a20,false);
                y+=10;
            }
            return;
        }
        g.blit(SOURCES_TEX,left+ROW_X,top+GROUP1_Y,0,152,ROW_W,GROUP_H);
        g.blit(SOURCES_TEX,left+ROW_X,top+GROUP2_Y,0,152,ROW_W,GROUP_H);
        boolean ignored=Util.getMillis()<ignoredUntil;
        var note=font.split(s.receivedAt()==0?ui("waiting"):!s.canManage()?ui("no_permission"):src(ignored?"ignored":"note"),W-16);
        for (int i=0;i<Math.min(2,note.size());i++) g.drawString(font,note.get(i),left+8,top+NOTE_Y+i*10,ignored?0x8b2a20:0x404040,false);
    }

    /** One source: tick box, name, status light, state and short reason. Stays hoverable, focusable and narrated while locked. */
    private final class Row extends AbstractButton {
        private final Source source,parent;
        private boolean on,dim;
        private Health health=Health.UNKNOWN;
        private Component state=Component.empty(),line=Component.empty(),brief=Component.empty();

        Row(Source source,Source parent,int x,int y) {
            super(x,y,ROW_W,LINE_H,name(source));
            this.source=source;
            this.parent=parent;
        }

        void update(SourceStatus.Snapshot s,Component lock,long now) {
            var e=entry(s,source);
            boolean known=s.receivedAt()!=0,parentOff=known && parent!=null && !entry(s,parent).enabled();
            on=e.enabled();
            dim=parentOff || known && !on;
            health=known && (!on || parentOff)?Health.DISABLED:e.health();
            state=parentOff?src("state.parent_off",name(parent)):src("state."+health.name().toLowerCase(Locale.ROOT));
            Component why=health==Health.DISABLED || health==Health.CHECKING || health==Health.OK?null:reason(e.reason());
            line=why==null?state:src("line",state,why);
            brief=why==null || health==Health.BACKUP_ONLY?state:why;
            // The age changes by itself, so it is left out of the narration; everything else is spoken.
            var spoken=Component.empty().append(src("desc."+source.name().toLowerCase(Locale.ROOT)));
            var tail=Component.empty();
            if (health==Health.BACKUP_ONLY) tail.append("\n").append(src("backup_only.tip"));
            if (why!=null) tail.append("\n").append(ui("reason",why));
            if (health!=Health.DISABLED && e.detail()!=null && !e.detail().isBlank()) tail.append("\n").append(src("detail",e.detail()));
            Component hint=lock!=null?lock:parentOff?src("parent_off.tip",name(parent)):src(on?"turn_off":"turn_on");
            var text=Component.empty().append(getMessage()).append("\n").append(spoken)
                    .append("\n").append(src("status",state)).append(tail).append("\n").append(age(e,now)).append("\n").append(hint);
            spoken.append(tail).append("\n").append(hint);
            tip(this,lock==null && !parentOff,text,spoken);
        }

        @Override public void onPress() {
            boolean target=!entry(SourceStatus.snapshot(),source).enabled();
            if (target && source==Source.YOUTUBE_RELAY) confirmRelay();
            else change(source,target);
        }
        @Override public boolean isActive() { return visible; }
        @Override public ComponentPath nextFocusPath(FocusNavigationEvent event) {
            return visible && !isFocused()?ComponentPath.leaf(this):null;
        }

        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            int x=getX()+(parent==null?4:17),y=getY();
            boolean lit=isHoveredOrFocused();
            if (lit) g.fill(getX()+2,y+(parent==null?2:0),getX()+ROW_W-1,y+(parent==null?LINE_H:LINE_H-1),0x18ffffff);
            int box=(!active?2:lit?1:0)*2+(on?1:0);
            g.blit(SOURCES_TEX,x,y+5,box*12,196,11,11);
            int room=getX()+ROW_W-4-(x+15);
            g.drawString(font,ellipsize(font,getMessage().getString(),room),x+15,y+2,dim?0xb8ab90:0xffffff,true);
            int light=switch (health) {
                case OK -> 0;
                case BACKUP_ONLY -> 1;
                case DOWN -> 2;
                case UNKNOWN -> 3;
                case DISABLED -> 4;
                case CHECKING -> 5+(int)(Util.getMillis()/120%8);
            };
            int color=switch (health) {
                case OK -> 0x9fffc5;
                case BACKUP_ONLY -> 0xffe07a;
                case DOWN -> 0xff9090;
                case CHECKING -> 0xffe1af;
                default -> 0xc8c8c8;
            };
            g.blit(SOURCES_TEX,x+15,y+12,light*8,208,7,7);
            g.drawString(font,ellipsize(font,(font.width(line)<=room-10?line:brief).getString(),room-10),x+25,y+11,color,true);
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) {
            out.add(NarratedElementType.TITLE,src(on?"narrate.on":"narrate.off",getMessage(),state));
        }
    }

    private final class PageTab extends AbstractButton {
        private final boolean page;
        PageTab(int x,boolean page) {
            super(x,top-TAB_H,TAB_W,TAB_H,src(page?"tab.sources":"tab.tools"));
            this.page=page;
        }
        @Override public void onPress() { page(page); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            boolean selected=page==sources;
            if (selected) g.blit(SOURCES_TEX,getX(),getY(),176,0,TAB_W,19);
            else g.blit(SOURCES_TEX,getX(),getY()+2,176,isHoveredOrFocused()?37:20,TAB_W,TAB_H-2);
            String text=ellipsize(font,getMessage().getString(),TAB_W-8);
            int x=getX()+(TAB_W-font.width(text))/2,y=getY()+(selected?5:6);
            g.drawString(font,text,x,y,selected?0x404040:0x303030,false);
            if (selected && isFocused() && minecraft.getLastInputType().isKeyboard())
                g.fill(x,y+9,x+font.width(text),y+10,0xff404040);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) {
            out.add(NarratedElementType.TITLE,src(page==sources?"narrate.tab_selected":"narrate.tab",getMessage()));
        }
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.popGuiLayer(); }

    @Override public void render(GuiGraphics g,int mx,int my,float pt) {
        g.fillGradient(0,0,width,height,0x70101010,0x80101010);
        g.pose().pushPose();
        g.pose().translate(0,0,50);
        if (sources) renderSources(g);
        else renderTools(g,mx,my);
        super.render(g,mx,my,pt);
        g.pose().popPose();
    }

    private void renderTools(GuiGraphics g,int mx,int my) {
        g.blit(TEX,left,top,0,0,W,H);
        g.drawString(font,ellipsize(font,title.getString(),W-28),left+8,top+6,0x404040,false);
        var s=ToolStatus.snapshot();
        long now=Util.getMillis();
        row(g,left+ROW_X,top+ROW1_Y,0,Component.literal("yt-dlp"),s.ytdlp(),s,mx,my,now);
        row(g,left+ROW_X,top+ROW2_Y,16,runtimeName(s),s.runtime(),s,mx,my,now);
        Component note=!s.serverSupports()?ui("server_old"):s.receivedAt()==0?ui("waiting")
                :!s.canManage()?ui("no_permission"):ui("server_runs");
        int color=!s.serverSupports()?0x8b2a20:0x404040;
        String line=ellipsize(font,note.getString(),W-16);
        g.drawString(font,line,left+8,top+73,color,false);
        if (!line.equals(note.getString()) && mx>=left+8 && mx<left+W-8 && my>=top+72 && my<top+82)
            setTooltipForNextRenderPass(font.split(note,200));
    }

    static Component runtimeName(Snapshot s) {
        return s.runtimeName()==null || s.runtimeName().isBlank()?ui("runtime"):ui("runtime_named",s.runtimeName());
    }

    private void row(GuiGraphics g,int x,int y,int icon,Component name,Part p,Snapshot s,int mx,int my,long now) {
        g.blit(TEX,x+3,y+4,icon,176,16,16);
        String version=p.version()==null?"":p.version();
        int vw=version.isBlank()?0:font.width(version);
        g.drawString(font,ellipsize(font,name.getString(),ROW_W-26-vw-(vw>0?4:0)),x+22,y+4,0xffffff,true);
        if (vw>0) g.drawString(font,version,x+ROW_W-4-vw,y+4,0xb8ab90,false);
        g.blit(TEX,x+22,y+14,led(p,s.serverSupports(),now)*8,168,7,7);
        Component state=stateText(p,s.serverSupports());
        boolean bar=s.serverSupports() && p.state()==State.DOWNLOADING && p.percent()>=0;
        int room=ROW_W-36-(bar?44:0);
        String text=ellipsize(font,state.getString(),room);
        g.drawString(font,text,x+32,y+13,stateColor(p,s.serverSupports()),true);
        if (bar) {
            int bx=x+ROW_W-48,pct=Math.max(0,Math.min(100,p.percent()));
            g.fill(bx,y+16,bx+44,y+19,0xff2a231d);
            g.fill(bx,y+16,bx+pct*44/100,y+19,0xffffbf61);
        }
        if (mx>=x && mx<x+ROW_W && my>=y && my<y+ROW_H) setTooltipForNextRenderPass(font.split(details(name,p,s),220));
    }

    static Component details(Component name,Part p,Snapshot s) {
        var out=Component.empty().append(name).append("\n").append(stateText(p,s.serverSupports()));
        if (p.version()!=null && !p.version().isBlank()) out.append("\n").append(ui("version",p.version()));
        if (p.detail()!=null && !p.detail().isBlank()) out.append("\n").append(ui("reason",p.detail()));
        return out;
    }

    static Component stateText(Part p,boolean supported) {
        if (!supported) return ui("state.unknown");
        return switch (p.state()) {
            case READY -> ui("state.ready");
            case DOWNLOADING -> p.percent()>=0?ui("state.downloading_pct",p.percent()):ui("state.downloading");
            case CHECKING -> ui("state.checking");
            case FAILED -> ui("state.failed");
            case MISSING -> ui("state.missing");
            case DISABLED -> ui("state.disabled");
            default -> ui("state.unknown");
        };
    }

    static int stateColor(Part p,boolean supported) {
        if (!supported) return 0xc8c8c8;
        return switch (p.state()) {
            case READY -> 0x9fffc5;
            case DOWNLOADING,CHECKING -> 0xffe1af;
            case FAILED,MISSING -> 0xff9090;
            default -> 0xc8c8c8;
        };
    }

    /** Sprite index in the LED strip of tools.png (u = index*8, v = 168). */
    static int led(Part p,boolean supported,long now) {
        if (!supported) return 4;
        return switch (p.state()) {
            case READY -> 0;
            case DOWNLOADING,CHECKING -> now/400%2==0?2:1;
            case FAILED -> 3;
            case MISSING -> 5;
            case DISABLED -> 6;
            default -> 4;
        };
    }

    static String ellipsize(Font font,String s,int width) {
        s=s.replace('\n',' ').replace('\r',' ');
        if (font.width(s)<=width) return s;
        return font.plainSubstrByWidth(s,Math.max(0,width-font.width("…")))+"…";
    }

    private final class Close extends AbstractButton {
        Close(int x,int y) {
            super(x,y,12,12,ui("close"));
            setTooltip(Tooltip.create(ui("close")));
        }
        @Override public void onPress() { onClose(); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            g.blit(TEX,getX(),getY(),isHoveredOrFocused()?54:42,152,12,12);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }
}
