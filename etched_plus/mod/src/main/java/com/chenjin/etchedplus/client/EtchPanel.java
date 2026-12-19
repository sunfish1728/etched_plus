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

@Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
public final class EtchPanel extends AbstractButton {
    private static final ResourceLocation GUI=new ResourceLocation("etched_plus","textures/gui/etching.png");
    private static EtchPanel panel;
    private final EtchingScreen screen;
    private final EditBox field;
    private EtchNet.Status status;
    private Component uploadFailure;
    private String failedAt;
    private Stage last=Stage.IDLE;
    private long changed;

    /** Left of the GUI keeps clear of JEI's ingredient list; fall back to the right when the window is too narrow. */
    static boolean leftSide(EtchingScreen s) { return s.getGuiLeft()>=80; }
    private int statusWidth() {
        return leftSide(screen)?Math.min(126,screen.getGuiLeft()-6):Math.max(64,Math.min(126,screen.width-getX()+20));
    }
    private int statusX() { return leftSide(screen)?screen.getGuiLeft()-4-statusWidth():getX()-22; }
    /** Screen areas JEI must keep free (used by the JEI plugin). */
    static java.util.List<net.minecraft.client.renderer.Rect2i> areas(EtchingScreen s) {
        var out=new java.util.ArrayList<net.minecraft.client.renderer.Rect2i>();
        for (var c:s.children()) {
            if (c instanceof EtchPanel p) {
                out.add(new net.minecraft.client.renderer.Rect2i(p.getX(),p.getY(),p.getWidth(),p.getHeight()));
                out.add(new net.minecraft.client.renderer.Rect2i(p.statusX()-3,p.getY()+21,p.statusWidth()+6,82));
            } else if (c instanceof UploadClient.UploadButton b)
                out.add(new net.minecraft.client.renderer.Rect2i(b.getX(),b.getY(),b.getWidth(),b.getHeight()));
        }
        return out;
    }
    static Component msg(String key,Object... args) { return Component.translatable("etched_plus.etch."+key,args); }
    private EtchPanel(EtchingScreen screen,EditBox field) {
        super(leftSide(screen)?screen.getGuiLeft()-74:screen.getGuiLeft()+200,screen.getGuiTop()+24,48,18,msg("button"));
        this.screen=screen;
        this.field=field;
        active=false;
        setTooltip(Tooltip.create(msg("need")));
        if (panel!=null && panel.screen.getMenu()==screen.getMenu()) {
            status=panel.status;
            last=panel.last;
            uploadFailure=panel.uploadFailure;
            failedAt=panel.failedAt;
        }
    }
    @SubscribeEvent public static void init(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof EtchingScreen s && Config.ETCH.get()) {
            var box=UploadClient.field(s);
            if (box!=null) event.addListener(panel=new EtchPanel(s,box));
        }
    }
    @SubscribeEvent public static void close(ScreenEvent.Closing e) {
        if (panel!=null && e.getScreen()==panel.screen) panel=null;
    }
    static void receive(EtchNet.Status s) {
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
        if (status!=null && status.url().equals(field.getValue())) return status.stage();
        return field.getValue().isBlank()?Stage.IDLE:Stage.RESOLVING;
    }
    private boolean canEtch() {
        if (stage()!=Stage.READY || !Config.ETCH.get()) return false;
        for (int i=0;i<=2;i++) if (!screen.getMenu().getSlot(i).hasItem()) return false;
        return true;
    }
    public void onPress() { if (canEtch()) EtchNet.submit(status); }
    protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    protected void renderWidget(GuiGraphics g,int mx,int my,float partial) {
        if (!Config.ETCH.get()) { active=false; return; }
        boolean enabled=canEtch();
        if (active!=enabled) {
            active=enabled;
            setTooltip(Tooltip.create(active?msg("button"):msg("need")));
        }
        int x=getX(),y=getY();
        g.blit(GUI,x,y,0,!active?36:isHoveredOrFocused()?18:0,48,18,128,128);
        g.drawCenteredString(Minecraft.getInstance().font,getMessage(),x+17+30/2,y+5,active?0xffffff:0xaaaaaa);
        drawStatus(g,statusX(),y+21,mx,my);
    }
    private void drawStatus(GuiGraphics g,int x,int y,int mx,int my) {
        var mc=Minecraft.getInstance();
        var font=mc.font;
        var stage=stage();
        long now=Util.getMillis();
        boolean failed=stage==Stage.FAILED,ready=stage==Stage.READY;
        boolean busy=!failed && !ready && stage!=Stage.IDLE;
        if (stage!=last) {
            last=stage;
            changed=now;
            if (ready || failed) mc.getSoundManager().play(SimpleSoundInstance.forUI(
                    (ready?EtchAssets.READY:EtchAssets.FAIL).get(),ready?1.2f:.7f,.45f));
        }
        if (failed && now-changed<300) x+=(int)(2.5*Math.sin((now-changed)*.09));
        int w=statusWidth(),h=ready?73:failed?82:busy?38:26;
        // Source is a subregion of a 128px sheet, so keep UV scale separate from slice dimensions.
        for (int i=0;i<3;i++) for (int j=0;j<3;j++) {
            g.blit(GUI,x+(i==0?0:i==1?4:w-4),y+(j==0?0:j==1?4:h-4),
                    i==1?w-8:4,j==1?h-8:4,i==0?0:i==1?4:28,72+(j==0?0:j==1?4:28),
                    i==1?24:4,j==1?24:4,128,128);
        }
        g.fill(x+4,y+4,x+w-4,y+h-4,0xe019171e);
        if (busy) {
            int f=(int)(now/105%8);
            g.blit(GUI,x+5,y+5,48+16*(f%4),16*(f/4),16,16,128,128);
        }
        int icon=ready?0:failed?1:stage==Stage.QUEUED?2:stage==Stage.DOWNLOADING?3:-1;
        if (icon>=0) g.blit(GUI,busy?x+w-15:x+7,busy?y+23:y+8,icon*9,56,9,9,128,128);
        int upload=UploadClient.uploadPercent();
        int value=upload>=0?upload:status==null?0:status.value();
        var line=msg(stage==Stage.DOWNLOADING && upload>=0?"uploading":stage.name().toLowerCase(Locale.ROOT),value);
        int left=x+(stage==Stage.IDLE?7:22);
        float scale=Math.min(1f,(w-6f-(left-x))/Math.max(1,font.width(line)));
        g.pose().pushPose();
        g.pose().translate(left,y+9,0);
        g.pose().scale(scale,scale,1);
        g.drawString(font,line,0,0,failed?0xff7575:ready?0x8bf3b0:0xffe1af,false);
        g.pose().popPose();
        if (busy) {
            g.blit(UploadClient.TEXTURE,x+8,y+25,20,0,40,5,64,64);
            boolean fixed=stage==Stage.DOWNLOADING || stage==Stage.VERIFYING;
            int width=stage==Stage.VERIFYING?40:fixed?value*40/100:10;
            g.blit(UploadClient.TEXTURE,x+8+(fixed?0:(int)(15+15*Math.sin(now*.006))),y+25,20,5,width,5,64,64);
        }
        Component tip=null;
        if (ready) {
            int s=status.seconds();
            var source=msg(status.source().name().toLowerCase(Locale.ROOT));
            String[] rows={status.title(),status.artist(),s<0?"--:--":String.format(Locale.ROOT,"%d:%02d",s/60,s%60),source.getString()};
            for (int i=0;i<rows.length;i++) {
                String row=font.width(rows[i])>w-14 ? font.plainSubstrByWidth(rows[i],w-22)+"…":rows[i];
                g.drawString(font,row,x+7,y+22+i*11,i==0?0xffffff:0xdfc6a2,false);
            }
            tip=Component.literal(String.join("\n",rows));
        } else if (failed) {
            tip=uploadFailure!=null?uploadFailure:status.reason();
            int row=0;
            for (var part:font.split(tip,w-14)) {
                if (row==5) break;
                g.drawString(font,part,x+7,y+22+row++*10,0xff8787,false);
            }
        }
        if (tip!=null && mx>=x && mx<x+w && my>=y && my<y+h)
            screen.setTooltipForNextRenderPass(font.split(tip,Math.min(210,screen.width-30)));
    }
}
