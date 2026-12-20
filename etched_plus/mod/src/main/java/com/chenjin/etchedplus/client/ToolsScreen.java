package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.client.ToolStatus.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Small "download tools" panel, pushed as a Forge GUI layer above the etching table (the menu stays open). */
public final class ToolsScreen extends Screen {
    static final ResourceLocation TEX=new ResourceLocation("etched_plus","textures/gui/tools.png");
    static final int W=176,H=150,ROW_X=7,ROW1_Y=17,ROW2_Y=42,ROW_W=162,ROW_H=24;
    private final Map<AbstractWidget,String> tips=new HashMap<>();
    private Button check,ytdlp,runtime,folder,back;
    private Close close;
    private int left,top,ticks;

    public ToolsScreen() { super(ui("title")); }

    static MutableComponent ui(String key,Object... args) { return Component.translatable("etched_plus.tools.ui."+key,args); }

    public static void open() {
        ToolStatus.request();
        Minecraft.getInstance().pushGuiLayer(new ToolsScreen());
    }

    @Override protected void init() {
        left=(width-W)/2;
        top=Math.max(2,(height-H)/2);
        tips.clear();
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
        if (ticks++%20==0) ToolStatus.request();
        refresh();
    }

    static boolean busy(Part p) { return p.state()==State.DOWNLOADING || p.state()==State.CHECKING; }

    private void refresh() {
        var s=ToolStatus.snapshot();
        boolean folderShown=ToolStatus.openFolderAvailable();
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
        String key=text.getString();
        if (!key.equals(tips.put(b,key))) b.setTooltip(Tooltip.create(text));
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.popGuiLayer(); }

    @Override public void render(GuiGraphics g,int mx,int my,float pt) {
        g.fillGradient(0,0,width,height,0x70101010,0x80101010);
        g.pose().pushPose();
        g.pose().translate(0,0,50);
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
        super.render(g,mx,my,pt);
        g.pose().popPose();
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
