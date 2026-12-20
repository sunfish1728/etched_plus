package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.chenjin.etchedplus.EtchRules.Stage;
import gg.moonflower.etched.client.screen.EtchingScreen;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarrationElementOutput;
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
        if (EtchCompat.etchingClient()) {
            var box=UploadClient.field(s);
            if (box!=null) event.addListener(panel=new EtchPanel(s,box));
        }
    }
    @SubscribeEvent public static void close(ScreenEvent.Closing e) {
        if (e.getScreen() instanceof EtchingScreen) latest=null;
        if (panel!=null && e.getScreen()==panel.screen) panel=null;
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
        String error=(Object)screen instanceof ErrorSource source ? source.etchedPlus$error() : null;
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
}
