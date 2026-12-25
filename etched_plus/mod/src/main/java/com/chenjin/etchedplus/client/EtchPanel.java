package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.chenjin.etchedplus.EtchRules.Stage;
import gg.moonflower.etched.client.screen.EtchingScreen;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.Locale;
import static com.chenjin.etchedplus.EtchLayout.*;

@Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
public final class EtchPanel extends AbstractButton {
    static final ResourceLocation GUI=new ResourceLocation("etched_plus","textures/gui/etching.png");
    private static EtchPanel panel;
    private final EtchingScreen screen;
    private final EditBox field;
    private EtchNet.Status status;
    private Component uploadFailure;
    private String failedAt;
    private Stage last=Stage.IDLE;
    private long changed;

    public interface ErrorSource { String etchedPlus$error(); }
    private long pulse;
    private String hint;

    static Component msg(String key,Object... args) { return Component.translatable("etched_plus.etch."+key,args); }
    private EtchPanel(EtchingScreen screen,EditBox field) {
        super(screen.getGuiLeft()+ETCH.x(),screen.getGuiTop()+ETCH.y(),ETCH.w(),ETCH.h(),msg("button"));
        field.setWidth(URL.w());
        field.setHighlightPos(field.getCursorPosition());
        this.screen=screen;
        this.field=field;
        active=false;
        if (panel!=null && panel.screen.getMenu()==screen.getMenu()) {
            status=panel.status;
            last=panel.last;
            changed=panel.changed;
            uploadFailure=panel.uploadFailure;
            failedAt=panel.failedAt;
        }
    }
    @SubscribeEvent public static void init(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof EtchingScreen s)) return;
        // A different menu than the one this panel followed: an earlier status is not for it.
        // Re-initialising the same screen (for example on resize) keeps the status.
        if (panel==null || panel.screen.getMenu()!=s.getMenu()) latest=null;
        card=null;
        if (EtchCompat.etchingClient()) {
            var box=UploadClient.field(s);
            if (box!=null) {
                event.addListener(panel=new EtchPanel(s,box));
                event.addListener(card=new GuideCard(panel));
            }
        }
        // Tool status lives in the title row, inside the window in both layouts.
        event.addListener(new ToolsButton(s));
        event.addListener(new LibraryScreen.Entry(s.getGuiLeft()+LIBRARY.x(),s.getGuiTop()+LIBRARY.y(),()->fillable(s),url->fill(s,url)));
        ToolStatus.request();
    }
    /** Etched hides its URL field until the slots are filled when our etching flow is off. */
    private static boolean fillable(EtchingScreen s) {
        var box=UploadClient.field(s);
        return box!=null && box.isVisible();
    }
    /** A song chosen in the library: same as typing its URL. */
    private static void fill(EtchingScreen s,String url) {
        var mc=Minecraft.getInstance();
        if (mc.screen==s && mc.player!=null && mc.player.containerMenu==s.getMenu() && fillable(s)) UploadClient.field(s).setValue(url);
    }
    @SubscribeEvent public static void close(ScreenEvent.Closing e) {
        if (e.getScreen() instanceof EtchingScreen) latest=null;
        if (panel!=null && e.getScreen()==panel.screen) { panel=null; card=null; }
    }
    // Last status for any etching menu, so a screenless view (Cinematic scene) can follow it too.
    // Cleared when a different etching menu opens or an etching screen closes, when a scene starts or ends, and on logout:
    // container ids are reused, so a stale status could match a new menu with the same id.
    private static EtchNet.Status latest;
    public static EtchNet.Status latest(int menu) {
        var s=latest;
        return s!=null && s.menu()==menu ? s : null;
    }
    public static void forgetLatest() { latest=null; }
    @SubscribeEvent public static void login(ClientPlayerNetworkEvent.LoggingIn e) {
        com.chenjin.etchedplus.CompatNet.connected(e.getConnection());
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        latest=null;
        com.chenjin.etchedplus.CompatNet.disconnected();
    }
    static void receive(EtchNet.Status s) {
        latest=s;
        if (panel!=null && panel.screen.getMenu().containerId==s.menu()) panel.status=s;
    }
    static void upload(Component error) {
        if (panel==null) return;
        panel.uploadFailure=error;
        panel.failedAt=panel.field.getValue();
    }
    private Stage stage() {
        int n=UploadClient.uploadPercent();
        if (n!=-1) return n==100 || n==-2 ? Stage.VERIFYING : Stage.DOWNLOADING;
        if (!field.getValue().equals(failedAt)) uploadFailure=null;
        if (uploadFailure!=null) return Stage.FAILED;
        if (status!=null && status.url().equals(field.getValue()) && status.stage()!=Stage.IDLE)
            return status.stage();
        if (field.getValue().isBlank()) return Stage.IDLE;
        if (!nativeError().isBlank()) return Stage.FAILED;
        var menu=screen.getMenu();
        return menu.getSlot(0).hasItem() && menu.getSlot(1).hasItem()?Stage.RESOLVING:Stage.IDLE;
    }

    private String nativeError() {
        // EtchingScreenMixin missing: no panel is created, but never cast blindly.
        String error=EtchCompat.supported("EtchingScreenMixin") && (Object)screen instanceof ErrorSource source ? source.etchedPlus$error() : null;
        return error==null ? "" : error;
    }

    private String missing(Stage stage) {
        var menu=screen.getMenu();
        return reason(!field.getValue().isBlank(),menu.getSlot(0).hasItem(),menu.getSlot(1).hasItem(),
                stage==Stage.READY,menu.getSlot(2).hasItem());
    }

    public void onPress() {
        if (EtchCompat.etchingClient() && missing(stage()).equals("button")) EtchNet.submit(status);
    }
    protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }

    protected void renderWidget(GuiGraphics g,int mx,int my,float partial) {
        if (!EtchCompat.etchingClient()) { active=false; return; }
        var stage=stage();
        long now=Util.getMillis();
        String next=missing(stage);
        if (!next.equals(hint)) {
            hint=next;
            active=hint.equals("button");
            if (active) pulse=now;
            setTooltip(Tooltip.create(msg(hint)));
        }
        int x=getX(),y=getY();
        int frame=!active?0:isHoveredOrFocused()?2:1;
        g.blit(GUI,x,y,0,frame*18,54,18,128,128);
        if (active && now-pulse<900) {
            float alpha=(float)Math.sin(Math.PI*(now-pulse)/900);
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();
            g.setColor(1,1,1,alpha);
            g.blit(GUI,x,y,0,54,54,18,128,128);
            g.setColor(1,1,1,1);
            com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        }
        text(g,getMessage().getString(),x+18,y+5,32,active?0xffffff:0xd0d0d0,true);
        drawStatus(g,screen.getGuiLeft()+STRIP.x(),screen.getGuiTop()+STRIP.y(),mx,my,displayStage(stage,hint),now);
    }

    private static void text(GuiGraphics g,String line,int x,int y,int width,int color,boolean center) {
        var font=Minecraft.getInstance().font;
        int pixels=font.width(line);
        float factor=scale(pixels,width);
        g.pose().pushPose();
        g.pose().translate(x+(center?(width-pixels*factor)/2:0),y+4*(1-factor),0);
        g.pose().scale(factor,factor,1);
        g.drawString(font,line,0,0,color,center);
        g.pose().popPose();
    }

    private Component failure() {
        if (uploadFailure!=null) return uploadFailure;
        if (status!=null && status.stage()==Stage.FAILED && status.url().equals(field.getValue()))
            return status.reason();
        return Component.literal(nativeError());
    }

    private void drawStatus(GuiGraphics g,int x,int y,int mx,int my,Stage stage,long now) {
        var mc=Minecraft.getInstance();
        var font=mc.font;
        boolean failed=stage==Stage.FAILED,ready=stage==Stage.READY;
        boolean busy=!failed && !ready && stage!=Stage.IDLE;
        if (stage!=last) {
            last=stage;
            changed=now;
            if (ready || failed) mc.getSoundManager().play(SimpleSoundInstance.forUI(
                    (ready?EtchAssets.READY:EtchAssets.FAIL).get(),ready?1.2f:.7f,.45f));
        }
        int shake=failed && now-changed<300?(int)(2.5*Math.sin((now-changed)*.09)):0;
        int frame=busy?(int)(now/105%8):ready?8:failed?9:10;
        g.blit(GUI,x+4+shake,y+2,(frame%8)*12,72+(frame/8)*12,12,12,128,128);
        int upload=UploadClient.uploadPercent();
        int value=upload>=0?upload:status==null?0:status.value();
        boolean transfer=stage==Stage.DOWNLOADING;
        String key=transfer && upload>=0?"uploading":stage.name().toLowerCase(Locale.ROOT);
        if (stage==Stage.IDLE && !field.getValue().isBlank()) key=hint;
        String line=msg(key,value).getString();
        // Server-side detail while resolving, e.g. "yt-dlp downloading 42%" before the lookup can start.
        if (stage==Stage.RESOLVING && upload<0 && status!=null && status.url().equals(field.getValue())) {
            String detail=status.reason().getString();
            if (!detail.isBlank()) line=detail;
        }
        Component tip=null;
        if (ready) {
            int s=status.seconds();
            String source=msg(status.source().name().toLowerCase(Locale.ROOT)).getString();
            String duration=s<0?"--:--":String.format(Locale.ROOT,"%d:%02d",s/60,s%60);
            tip=Component.literal(String.join("\n",status.title(),status.artist(),duration,source));
            line+=" "+status.title()+" - "+status.artist();
        } else if (failed) {
            tip=failure();
            if (!tip.getString().isBlank()) line=tip.getString();
            if (onlineFailure()) tip=Component.empty().append(tip).append("\n").append(Component.translatable(HINT));
        }
        line=line.replace('\n',' ').replace('\r',' ');
        int width=64;
        if ((failed || ready) && font.width(line)>width)
            line=font.plainSubstrByWidth(line,width-font.width("…"))+"…";
        text(g,line,x+18+shake,y+(transfer?3:4),width,failed?0xff9090:ready?0x9fffc5:0xffe1af,false);
        if (transfer) {
            g.fill(x+4,y+13,x+84,y+15,0xff2a231d);
            g.fill(x+4,y+13,x+4+Math.max(0,Math.min(100,value))*80/100,y+15,0xffffbf61);
        }
        if (tip!=null && mx>=x && mx<x+STRIP.w() && my>=y && my<y+STRIP.h())
            screen.setTooltipForNextRenderPass(font.split(tip,Math.min(220,screen.width-30)));
    }
    // ---- phase 19: tool status + gear in the title row, and the online-failure guidance card ----------------
    static final String HINT="etched_plus.online.hint.manual";
    /** Title row, inside the window: two status LEDs (x+1, x+10) and the 14x14 gear (x+21). */
    public static final Rect TOOLS=new Rect(136,4,35,14);
    private static GuideCard card;

    /** The lookup for the URL in the field failed in the online (yt-dlp) path. */
    boolean onlineFailure() {
        return uploadFailure==null && UploadClient.uploadPercent()==-1 && status!=null && status.stage()==Stage.FAILED
                && status.url().equals(field.getValue()) && ToolStatus.lastFailureWasOnline();
    }

    /** Screen areas outside the etching window drawn right now (the guidance card), e.g. for JEI exclusion. */
    public static java.util.List<Rect2i> extraAreas() {
        var c=card;
        return c!=null && c.visible ? java.util.List.of(new Rect2i(c.getX(),c.getY(),c.getWidth(),c.getHeight())) : java.util.List.of();
    }

    static final class ToolsButton extends AbstractButton {
        private long asked;
        private String tipText;
        ToolsButton(EtchingScreen s) {
            super(s.getGuiLeft()+TOOLS.x(),s.getGuiTop()+TOOLS.y(),TOOLS.w(),TOOLS.h(),ToolsScreen.ui("title"));
        }
        @Override public void onPress() { ToolsScreen.open(); }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            long now=Util.getMillis();
            if (now-asked>=1000) { asked=now; ToolStatus.request(); }
            var s=ToolStatus.snapshot();
            boolean ok=s.serverSupports();
            int x=getX(),y=getY();
            g.blit(ToolsScreen.TEX,x+1,y+3,ToolsScreen.led(s.ytdlp(),ok,now)*8,168,7,7);
            g.blit(ToolsScreen.TEX,x+10,y+3,ToolsScreen.led(s.runtime(),ok,now)*8,168,7,7);
            g.blit(ToolsScreen.TEX,x+21,y,isHoveredOrFocused()?14:0,152,14,14);
            var tip=Component.empty().append(ToolsScreen.ui("title"))
                    .append("\n").append(ToolsScreen.ui("summary","yt-dlp",ToolsScreen.stateText(s.ytdlp(),ok)))
                    .append("\n").append(ToolsScreen.ui("summary",ToolsScreen.runtimeName(s),ToolsScreen.stateText(s.runtime(),ok)));
            if (!ok) tip.append("\n").append(ToolsScreen.ui("server_old"));
            tip.append("\n").append(ToolsScreen.ui("open_hint"));
            String key=tip.getString();
            if (!key.equals(tipText)) { tipText=key; setTooltip(Tooltip.create(tip)); }
        }
    }

    /** Left of the window (right edge at guiLeft-4): hint + "upload local file" + "open link in browser". */
    static final class GuideCard extends AbstractWidget {
        private static final int FULL_MAX=112,FULL_MIN=72,COMPACT=22,MAX_LINES=6;
        private final EtchPanel owner;
        private final Button upload,link;
        private Boolean compact;
        private String uploadTip;

        GuideCard(EtchPanel owner) {
            super(0,0,0,0,Component.translatable(HINT));
            this.owner=owner;
            upload=Button.builder(ToolsScreen.ui("upload"),b->UploadClient.start(null)).size(80,18).build();
            link=Button.builder(ToolsScreen.ui("open_link"),b->openLink(owner.field.getValue().trim())).size(80,18).build();
            link.setTooltip(Tooltip.create(ToolsScreen.ui("open_link.tip")));
            visible=false;
        }

        static boolean web(String url) {
            try {
                var u=new java.net.URI(url);
                String scheme=u.getScheme();
                return scheme!=null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) && u.getHost()!=null;
            } catch (java.net.URISyntaxException | RuntimeException e) { return false; }
        }

        static void openLink(String url) {
            if (!web(url)) return;
            var mc=Minecraft.getInstance();
            mc.pushGuiLayer(new ConfirmLinkScreen(ok->{
                if (ok) Util.getPlatform().openUri(url);
                mc.popGuiLayer();
            },url,false));
        }

        /** Positions the card and its buttons; false when it must stay hidden. */
        private boolean layout() {
            var s=owner.screen;
            int room=s.getGuiLeft()-6;
            if (room<COMPACT || !owner.onlineFailure()) return false;
            boolean small=room<FULL_MIN;
            if (!Boolean.valueOf(small).equals(compact)) {
                compact=small;
                upload.setMessage(small?Component.empty():ToolsScreen.ui("upload"));
                link.setMessage(small?Component.empty():ToolsScreen.ui("open_link"));
                link.setTooltip(Tooltip.create(small?Component.empty().append(ToolsScreen.ui("open_link"))
                        .append("\n").append(ToolsScreen.ui("open_link.tip")):ToolsScreen.ui("open_link.tip")));
                uploadTip=null;
            }
            link.visible=web(owner.field.getValue().trim());
            int w=small?COMPACT:Math.min(FULL_MAX,room),x=s.getGuiLeft()-4-w,y=s.getGuiTop()+20,by;
            if (small) {
                by=y+2;
                upload.setX(x+2); upload.setY(by); upload.setWidth(18);
                link.setX(x+2); link.setY(by+20); link.setWidth(18);
            } else {
                int lines=Math.min(MAX_LINES,Minecraft.getInstance().font.split(getMessage(),w-10).size());
                by=y+16+lines*9+3;
                upload.setX(x+5); upload.setY(by); upload.setWidth(w-10);
                link.setX(x+5); link.setY(by+20); link.setWidth(w-10);
            }
            setX(x); setY(y); setWidth(w);
            setHeight(by-y+18+(link.visible?20:0)+(small?2:5));
            boolean can=UploadClient.available(),busy=UploadClient.busy();
            upload.active=can && !busy;
            Component tip=ToolsScreen.ui(!can?"upload.unavailable":busy?"upload.busy":"upload.tip");
            if (small) tip=Component.empty().append(ToolsScreen.ui("upload")).append("\n").append(tip)
                    .append("\n\n").append(getMessage());
            if (!tip.getString().equals(uploadTip)) { uploadTip=tip.getString(); upload.setTooltip(Tooltip.create(tip)); }
            return true;
        }

        @Override public void render(GuiGraphics g,int mx,int my,float pt) {
            visible=layout();
            super.render(g,mx,my,pt);
        }

        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            int x=getX(),y=getY(),w=getWidth();
            g.blitNineSliced(ToolsScreen.TEX,x,y,w,getHeight(),4,32,32,64,176);
            var font=Minecraft.getInstance().font;
            if (!compact) {
                g.blit(ToolsScreen.TEX,x+5,y+5,32,176,9,9);
                g.drawString(font,ToolsScreen.ellipsize(font,ToolsScreen.ui("hint_title").getString(),w-21),x+16,y+6,0x8b2a20,false);
                var lines=font.split(getMessage(),w-10);
                for (int i=0;i<Math.min(MAX_LINES,lines.size());i++) g.drawString(font,lines.get(i),x+5,y+16+i*9,0x404040,false);
                boolean overText=mx>=x && mx<x+w && my>=y && my<upload.getY();
                if (overText && lines.size()>MAX_LINES) owner.screen.setTooltipForNextRenderPass(font.split(getMessage(),220));
            }
            upload.render(g,mx,my,pt);
            if (link.visible) link.render(g,mx,my,pt);
            if (compact) {
                g.blit(ToolsScreen.TEX,upload.getX()+5,upload.getY()+4,41,176,9,9);
                if (link.visible) g.blit(ToolsScreen.TEX,link.getX()+5,link.getY()+5,51,176,9,9);
            }
        }

        @Override public boolean mouseClicked(double mx,double my,int button) {
            if (!visible) return false;
            if (upload.mouseClicked(mx,my,button)) return true;
            if (link.visible && link.mouseClicked(mx,my,button)) return true;
            return isMouseOver(mx,my); // swallow clicks on the card so a carried item is not thrown
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }
}
