package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.EtchAssets;
import com.chenjin.etchedplus.EtchRules.Stage;
import gg.moonflower.etched.client.screen.RadioScreen;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import java.util.List;

/**
 * Radio screen upgrade (phase 20). Layout relative to guiLeft/guiTop, window 176x{@link #H}:
 * title (8,6); song library button (120,3,14,14); tool LEDs + gear (136,3,35,14); URL field slot (7,17,144,16) with the paper field (8,18,142,14) and the
 * EditBox (10,21) 136 wide; upload button (152,17,16,16); status strip (7,35,162,15); Etched's Done button below the
 * window (replaced by an identical one that submits through {@link RadioClient}); failure guide left of the window.
 * Enter in the field tunes in and keeps the screen open (progress visible); Done tunes in and closes.
 */
@Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
public final class RadioPanel extends AbstractWidget {
    public static final int H=56;
    static final ResourceLocation TEX=new ResourceLocation("etched_plus","textures/gui/radio_panel.png");
    static final int FIELD_W=136,STRIP_X=7,STRIP_Y=35,STRIP_W=162,STRIP_H=15,UPLOAD_X=152,UPLOAD_Y=17,TOOLS_X=136,TOOLS_Y=3,LIBRARY_X=120;

    /** Implemented by mixin/RadioScreenMixin on Etched's RadioScreen. */
    public interface Host {
        boolean etchedPlus$radio();
        EditBox etchedPlus$url();
        boolean etchedPlus$canEdit();
    }

    private static RadioPanel panel;
    private static Guide card;
    private final AbstractContainerScreen<?> screen;
    private final Host host;
    private boolean edited;
    private final EditBox field;
    /** Field text we put there (Etched's Url or the display link); while the field still shows it, it follows the radio. */
    private String auto;
    private boolean uploading,follow;
    private String displayAtUpload,fieldAtUpload,failedAt;
    private Component uploadFailure;
    private Stage last;
    private long changed;

    static MutableComponent ui(String key,Object... args) { return Component.translatable("etched_plus.radio.ui."+key,args); }

    private RadioPanel(AbstractContainerScreen<?> screen,Host host) {
        super(screen.getGuiLeft()+STRIP_X,screen.getGuiTop()+STRIP_Y,STRIP_W,STRIP_H,Component.empty());
        this.screen=screen;
        this.host=host;
        this.field=host.etchedPlus$url();
        active=false; // display only: no click sound, clicks fall through
        var old=panel;
        if (old!=null && old.screen==screen) { // resize: same screen, keep state
            auto=old.auto; uploading=old.uploading; follow=old.follow; displayAtUpload=old.displayAtUpload;
            fieldAtUpload=old.fieldAtUpload; failedAt=old.failedAt; edited=old.edited;
            uploadFailure=old.uploadFailure; last=old.last; changed=old.changed;
        }
    }

    // ---- hooks used by the mixin ----------------------------------------------------------------------------
    public static boolean enabled() {
        try { return RadioClient.channelPresent(); }
        catch (RuntimeException | LinkageError e) { return false; }
    }

    public static void background(GuiGraphics g,AbstractContainerScreen<?> s) {
        int x=s.getGuiLeft(),y=s.getGuiTop();
        boolean edit=s instanceof Host h && h.etchedPlus$canEdit();
        g.blit(TEX,x,y,0,0,176,H,256,128);
        g.blit(TEX,x+8,y+18,0,edit?58:72,142,14,256,128);
    }

    /** Etched's receiveUrl just put the radio's Url (maybe our storage link) into the field: show the original link. */
    public static void received(AbstractContainerScreen<?> s) {
        var p=panel;
        if (p!=null && p.screen==s) {
            p.auto=p.field.getValue();
            p.edited=false;
            p.sync();
        }
    }

    // ---- screen events ----------------------------------------------------------------------------------------
    @SubscribeEvent public static void init(ScreenEvent.Init.Post e) {
        if (!(e.getScreen() instanceof RadioScreen rs) || !((Object)rs instanceof Host h) || !h.etchedPlus$radio()
                || h.etchedPlus$url()==null) return;
        var s=(AbstractContainerScreen<?>)rs;
        var field=h.etchedPlus$url();
        field.setWidth(FIELD_W);
        var p=new RadioPanel(s,h);
        if (p.auto==null) p.auto=field.getValue();
        field.setResponder(value->{ if (!value.equals(p.auto)) p.edited=true; });
        panel=p;
        // Replace Etched's Done (it sends ServerboundSetUrlPacket directly) with the same button submitting through us.
        for (var child:List.copyOf(e.getListenersList()))
            if (child instanceof Button b && CommonComponents.GUI_DONE.equals(b.getMessage())) {
                e.removeListener(b);
                e.addListener(Button.builder(CommonComponents.GUI_DONE,x->p.done()).bounds(b.getX(),b.getY(),b.getWidth(),b.getHeight()).build());
            }
        e.addListener(p);
        e.addListener(new Upload(p));
        e.addListener(new Tools(s));
        e.addListener(new LibraryScreen.Entry(s.getGuiLeft()+LIBRARY_X,s.getGuiTop()+TOOLS_Y,p::editable,url->fill(s,url)));
        e.addListener(card=new Guide(p));
        ToolStatus.request();
    }

    @SubscribeEvent public static void key(ScreenEvent.KeyPressed.Pre e) {
        var p=panel;
        if (p==null || e.getScreen()!=p.screen) return;
        int k=e.getKeyCode();
        if ((k==GLFW.GLFW_KEY_ENTER || k==GLFW.GLFW_KEY_KP_ENTER) && p.field.isFocused()) {
            p.apply();
            e.setCanceled(true);
        }
    }

    @SubscribeEvent public static void closing(ScreenEvent.Closing e) {
        if (panel!=null && e.getScreen()==panel.screen) { panel=null; card=null; }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) { panel=null; card=null; }

    /** The guide card's rect while it is drawn (left of the window), e.g. for JEI exclusion areas. */
    public static List<Rect2i> extraAreas() {
        var c=card;
        return c!=null && c.visible?List.of(new Rect2i(c.getX(),c.getY(),c.getWidth(),c.getHeight())):List.of();
    }

    // ---- actions ------------------------------------------------------------------------------------------------
    /** A song chosen in the library: same as typing its URL. Enter or Done then tunes in as usual. */
    private static void fill(AbstractContainerScreen<?> s,String url) {
        var p=panel;
        if (p==null || p.screen!=s || Minecraft.getInstance().screen!=s || !p.editable()) return;
        p.field.setValue(url);
        s.setFocused(p.field);
    }
    private BlockPos radio() { return RadioClient.position(); }
    private boolean editable() { return host.etchedPlus$canEdit() && radio()!=null; }
    private String input() { return field.getValue(); }
    private boolean unchanged(String in) { return in.equals(RadioClient.displayUrl(radio())); }

    private boolean apply() {
        if (!editable()) return false;
        String in=input();
        var st=RadioClient.status(radio());
        if (com.chenjin.etchedplus.RadioNet.duplicate(in,st.input(),st.stage())) return true;
        uploadFailure=null;
        follow=false;
        return RadioClient.submit(radio(),in);
    }

    private void done() {
        // An untouched reopened menu displays the old station while a different import runs.
        if (host.etchedPlus$canEdit() && (edited || !input().equals(auto)) && !apply()) return;
        screen.onClose();
    }

    private void upload() {
        if (!editable() || !UploadClient.available() || UploadClient.busy()) return;
        displayAtUpload=RadioClient.displayUrl(radio());
        fieldAtUpload=field.getValue();
        uploadFailure=null;
        uploading=follow=true;
        RadioClient.uploadInto(radio());
    }

    /** Keep the field on the radio's display link while the player has not typed over it. */
    private void sync() {
        if (!editable()) return;
        String d=RadioClient.displayUrl(radio()),v=field.getValue();
        if (d==null) return;
        if (follow && !v.equals(fieldAtUpload)) follow=false;
        if (follow && !d.isEmpty() && !d.equals(displayAtUpload)) { set(d); follow=false; }
        else if (v.equals(auto) && !edited && !d.equals(v)) set(d);
        else if (v.equals(d)) {
            var status=RadioClient.status(radio());
            if (v.equals(status.input()) && (status.stage()==Stage.READY || status.stage()==Stage.IDLE)) {
                auto=v;
                edited=false;
            }
        }
    }
    private void set(String v) { field.setValue(v); auto=v; edited=false; }

    // ---- status strip -------------------------------------------------------------------------------------------
    private record View(Stage stage,String key,String line,Component tip,int bar,int frame) {}

    private View view(long now) {
        String in=input();
        int up=UploadClient.uploadPercent();
        if (uploading && up==-1) {
            uploading=false;
            uploadFailure=UploadClient.failure();
            if (uploadFailure!=null) { failedAt=in; follow=false; }
        }
        if (uploading) {
            if (up==-2) return new View(Stage.RESOLVING,"choosing",ui("choosing").getString(),null,-1,busy(now));
            if (up==100) return new View(Stage.VERIFYING,"verifying",EtchPanel.msg("verifying").getString(),null,-1,busy(now));
            return new View(Stage.DOWNLOADING,"uploading",EtchPanel.msg("uploading",up).getString(),null,up,busy(now));
        }
        if (uploadFailure!=null && in.equals(failedAt))
            return new View(Stage.FAILED,"failed",uploadFailure.getString(),uploadFailure,-1,9);
        var st=RadioClient.status(radio());
        if (st.stage()!=Stage.IDLE && (st.stage()!=Stage.READY ||
                !in.isEmpty() && in.equals(st.input()) && unchanged(in))) {
            Component reason=st.reason()==null?Component.empty():st.reason();
            String detail=reason.getString();
            return switch (st.stage()) {
                case RESOLVING -> new View(Stage.RESOLVING,"resolving",detail.isBlank()?EtchPanel.msg("resolving").getString():detail,
                        detail.isBlank()?null:reason,-1,busy(now));
                case QUEUED -> new View(Stage.QUEUED,"queued",EtchPanel.msg("queued",st.value()).getString(),null,-1,busy(now));
                case DOWNLOADING -> new View(Stage.DOWNLOADING,"downloading",EtchPanel.msg("downloading",st.value()).getString(),
                        null,Math.max(0,st.value()),busy(now));
                case VERIFYING -> new View(Stage.VERIFYING,"verifying",EtchPanel.msg("verifying").getString(),null,-1,busy(now));
                case READY -> new View(Stage.READY,"ready",ui("ready").getString(),ui("tuned.tip",in),-1,8);
                default -> {
                    var tip=Component.empty().append(detail.isBlank()?EtchPanel.msg("failed"):reason);
                    if (st.online()) tip.append("\n").append(Component.translatable(EtchPanel.HINT));
                    yield new View(Stage.FAILED,"failed",detail.isBlank()?EtchPanel.msg("failed").getString():detail,tip,-1,9);
                }
            };
        }
        if (in.isEmpty()) return new View(Stage.IDLE,"empty",ui("empty").getString(),null,-1,10);
        if (unchanged(in)) return new View(Stage.IDLE,"tuned",ui("tuned").getString(),ui("tuned.tip",in),-1,11);
        return new View(Stage.IDLE,"pending",ui("pending").getString(),ui("pending.tip"),-1,10);
    }
    private static int busy(long now) { return (int)(now/140%8); }

    /** The server reported an online (yt-dlp) failure for the submitted link. */
    boolean onlineFailure() {
        if (uploading || uploadFailure!=null && input().equals(failedAt)) return false;
        var st=RadioClient.status(radio());
        return st.stage()==Stage.FAILED && st.online() && st.input()!=null && !st.input().isEmpty();
    }

    @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
        sync();
        long now=Util.getMillis();
        var v=view(now);
        var mc=Minecraft.getInstance();
        if (last==null) last=v.stage();
        else if (v.stage()!=last) {
            last=v.stage();
            changed=now;
            if (last==Stage.READY || last==Stage.FAILED) mc.getSoundManager().play(SimpleSoundInstance.forUI(
                    (last==Stage.READY?EtchAssets.READY:EtchAssets.FAIL).get(),last==Stage.READY?1.2f:.7f,.45f));
        }
        boolean failed=v.stage()==Stage.FAILED;
        int shake=failed && now-changed<300?(int)(2.5*Math.sin((now-changed)*.09)):0;
        int x=getX(),y=getY();
        g.blit(TEX,x+3+shake,y+2,v.frame()*12,106,12,12,256,128);
        var font=mc.font;
        boolean bar=v.bar()>=0;
        int color=failed?0xff9090:v.stage()==Stage.READY || v.key().equals("tuned")?0x9fffc5
                :v.stage()==Stage.IDLE?0xc8bca4:0xffe1af;
        String text=v.line();
        String line=ToolsScreen.ellipsize(font,text,STRIP_W-22);
        g.drawString(font,line,x+18+shake,y+(bar?2:4),color,false);
        if (bar) {
            int pct=Math.max(0,Math.min(100,v.bar()));
            g.fill(x+18,y+11,x+158,y+13,0xff2a231d);
            g.fill(x+18,y+11,x+18+pct*140/100,y+13,0xffffbf61);
        }
        if (mx>=x && mx<x+width && my>=y && my<y+height) {
            Component tip=v.tip();
            if (tip==null && !line.equals(text)) tip=Component.literal(text);
            if (tip!=null) screen.setTooltipForNextRenderPass(font.split(tip,Math.min(220,screen.width-30)));
        }
    }
    @Override protected void updateWidgetNarration(NarrationElementOutput out) {}

    // ---- upload button (16x16 right of the field) --------------------------------------------------------------
    static final class Upload extends AbstractButton {
        private final RadioPanel owner;
        private String tipKey;
        Upload(RadioPanel owner) {
            super(owner.screen.getGuiLeft()+UPLOAD_X,owner.screen.getGuiTop()+UPLOAD_Y,16,16,ui("upload"));
            this.owner=owner;
        }
        @Override public void onPress() { owner.upload(); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            boolean can=UploadClient.available(),busy=UploadClient.busy(),edit=owner.editable();
            active=can && !busy && edit;
            String key=!can?"tools.ui.upload.unavailable":busy?"tools.ui.upload.busy":"radio.ui.upload.tip";
            if (!key.equals(tipKey)) {
                tipKey=key;
                setTooltip(Tooltip.create(Component.empty().append(ui("upload")).append("\n")
                        .append(Component.translatable("etched_plus."+key))));
            }
            g.blit(TEX,getX(),getY(),!active?32:isHoveredOrFocused()?16:0,88,16,16,256,128);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }

    // ---- tool LEDs + gear in the title row (same as the etching table) ------------------------------------------
    static final class Tools extends AbstractButton {
        private long asked;
        private String tipText;
        Tools(AbstractContainerScreen<?> s) {
            super(s.getGuiLeft()+TOOLS_X,s.getGuiTop()+TOOLS_Y,35,14,ToolsScreen.ui("title"));
        }
        @Override public void onPress() { if (panel!=null && panel.editable()) ToolsScreen.open(); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            long now=Util.getMillis();
            active=panel!=null && panel.editable();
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
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }

    // ---- online-failure guide, left of the window (right edge guiLeft-4, top guiTop) ----------------------------
    static final class Guide extends AbstractWidget {
        private static final int FULL_MAX=112,FULL_MIN=72,COMPACT=22,MAX_LINES=6;
        private final RadioPanel owner;
        private final Button upload,link;
        private Boolean compact;
        private String uploadTip;

        Guide(RadioPanel owner) {
            super(0,0,0,0,Component.translatable(EtchPanel.HINT));
            this.owner=owner;
            upload=Button.builder(ToolsScreen.ui("upload"),b->owner.upload()).size(80,18).build();
            link=Button.builder(ToolsScreen.ui("open_link"),b->EtchPanel.GuideCard.openLink(RadioClient.status(owner.radio()).input())).size(80,18).build();
            visible=false;
        }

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
            link.visible=EtchPanel.GuideCard.web(RadioClient.status(owner.radio()).input());
            int w=small?COMPACT:Math.min(FULL_MAX,room),x=s.getGuiLeft()-4-w,y=s.getGuiTop(),by;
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
            upload.active=can && !busy && owner.editable();
            Component tip=!can?ToolsScreen.ui("upload.unavailable"):busy?ToolsScreen.ui("upload.busy"):ui("upload.tip");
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
            return isMouseOver(mx,my);
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }

}
