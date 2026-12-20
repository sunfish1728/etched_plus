package com.chenjin.etchedplus.compat.cinematic;

import com.chenjin.etchedplus.Config;
import com.chenjin.etchedplus.EtchLayout;
import com.chenjin.etchedplus.EtchNet;
import com.chenjin.etchedplus.EtchRules.Stage;
import com.chenjin.etchedplus.client.EtchPanel;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.dyslexic.cinematic.client.Picking;
import dev.dyslexic.cinematic.client.SceneScreen;
import gg.moonflower.etched.common.item.ComplexMusicLabelItem;
import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
import gg.moonflower.etched.common.item.MusicLabelItem;
import gg.moonflower.etched.common.menu.EtchingMenu;
import gg.moonflower.etched.common.network.EtchedMessages;
import gg.moonflower.etched.common.network.play.ServerboundSetUrlPacket;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

// Etching table scene: disc and label are laid on the table by hand, everything the
// Etched Plus panel does (link, progress, label style, Etch) is drawn beside it.
// No new packets: the link goes through Etched's own ServerboundSetUrlPacket, the label
// style through the menu button click, and Etch through EtchNet.submit, exactly like EtchPanel.
final class EtchingStation extends TopStation<EtchingMenu> {
    private static final ResourceLocation GUI=new ResourceLocation("etched_plus","textures/gui/etching.png");
    private static final int W=176, H=76, PATTERNS=6;
    private static final long SUBMIT_TIMEOUT_MS=3000L;
    private enum Target { NONE, URL, PATTERN, ETCH, UPLOAD }

    // Upload button (next to the link box). The file dialog runs on UploadClient's worker thread.
    private boolean ended;
    private net.minecraft.network.chat.Component shownUploadFailure=com.chenjin.etchedplus.client.UploadClient.failure();
    private String uploadFailedAt;
    private String url="";
    private boolean submitted;
    private long submittedAt;
    private EtchNet.Status submittedStatus;
    private Target target=Target.NONE;
    private int hoverPattern=-1;
    private int panelX=-1000, panelY=-1000;
    private String hint="link";

    EtchingStation(BlockPos pos,Direction side) {
        super(pos,side,StationIds.ETCHING_MENU,StationIds.ETCHING_INPUTS,6/16.0);
        EtchPanel.forgetLatest(); // a new scene is a new menu; an earlier status must not show up in it
    }

    // With the Etched Plus flow off, Etched's own result slot is taken by hand like the inputs.
    @Override protected int slots() { return com.chenjin.etchedplus.EtchCompat.etchingClient() ? 2 : 3; }
    @Override protected boolean takeable(int slot) { return slot<2 || !com.chenjin.etchedplus.EtchCompat.etchingClient(); }
    @Override protected Vec3 restPoint(int slot) {
        return switch (slot) {
            case 0 -> top.add(right().scale(-.17)).add(forward().scale(.02));
            case 1 -> top.add(right().scale(.17)).add(forward().scale(.02));
            default -> top.add(forward().scale(.2));
        };
    }
    @Override protected float itemScale(int slot) { return slot==0 ? .3f : .24f; }
    @Override public Component hint() { return Component.translatable("etched_plus.cinematic.hint.etching"); }

    private static Component msg(String key,Object... args) { return Component.translatable("etched_plus.etch."+key,args); }
    private EtchNet.Status status() {
        var menu=menu();
        return menu==null ? null : EtchPanel.latest(menu.containerId);
    }
    // Upload failure that still applies to the current link text (cleared once the link changes).
    private net.minecraft.network.chat.Component uploadFailure() {
        var f=com.chenjin.etchedplus.client.UploadClient.failure();
        if (f!=shownUploadFailure) { shownUploadFailure=f; uploadFailedAt=url; }
        return f!=null && url.equals(uploadFailedAt) ? f : null;
    }
    private boolean uploading() { return com.chenjin.etchedplus.client.UploadClient.uploadPercent()!=-1; }
    private boolean downloading() {
        var status=status();
        if (status==null || !status.url().equals(url)) return false;
        var s=status.stage();
        return s==Stage.QUEUED || s==Stage.DOWNLOADING || s==Stage.VERIFYING;
    }
    private void refreshSubmitted() {
        if (!submitted) return;
        var current=status();
        if (Util.getMillis()-submittedAt>=SUBMIT_TIMEOUT_MS
                || current!=null && current!=submittedStatus) {
            submitted=false;
            submittedStatus=null;
        }
    }
    // Same rule as the screen button: usable when the server allows uploads; while one runs it cancels.
    // Not while an etch was submitted or a download of the current link is in progress.
    private boolean uploadActive() {
        refreshSubmitted();
        if (submitted) return false;
        if (uploading()) return true;
        return com.chenjin.etchedplus.client.UploadClient.available() && !downloading();
    }
    private void pressUpload() {
        if (!uploadActive()) { deny(); return; }
        sound(SoundEvents.UI_BUTTON_CLICK.value(),.4f,1f);
        if (uploading()) { com.chenjin.etchedplus.client.UploadClient.cancelCurrent(); return; }
        uploadFailedAt=null;
        var startedMenu=menu();
        // Client thread; the native dialog is opened by UploadClient's own worker thread.
        com.chenjin.etchedplus.client.UploadClient.start(link -> {
            if (ended || menu()!=startedMenu) return false; // scene or menu changed: print link in chat instead
            setUrl(link);
            return true;
        });
    }

    private Stage stage() {
        int up=com.chenjin.etchedplus.client.UploadClient.uploadPercent();
        if (up!=-1) return up==100 || up==-2 ? Stage.VERIFYING : Stage.DOWNLOADING;
        if (uploadFailure()!=null) return Stage.FAILED;
        var status=status();
        if (status!=null && status.url().equals(url) && status.stage()!=Stage.IDLE) return status.stage();
        if (url.isBlank()) return Stage.IDLE;
        return !slot(0).isEmpty() && !slot(1).isEmpty() ? Stage.RESOLVING : Stage.IDLE;
    }
    private String missing(Stage stage) {
        var menu=menu();
        boolean result=menu!=null && menu.getSlot(2).hasItem();
        return EtchLayout.reason(!url.isBlank(),!slot(0).isEmpty(),!slot(1).isEmpty(),stage==Stage.READY,result);
    }
    private boolean canEtch() {
        refreshSubmitted();
        return com.chenjin.etchedplus.EtchCompat.etchingClient() && !submitted && missing(stage()).equals("button") && status()!=null;
    }

    private void setUrl(String value) {
        if (value==null) return;
        value=value.replace('\n',' ').replace('\r',' ').trim();
        if (value.length()>32767) value=value.substring(0,32767);
        if (value.equals(url)) return;
        url=value;
        EtchedMessages.PLAY.sendToServer(new ServerboundSetUrlPacket(url));
    }

    // ---- screen-space panel --------------------------------------------------------------
    private boolean in(double[] m,int x,int y,int w,int h) {
        return m!=null && m[0]>=x && m[0]<x+w && m[1]>=y && m[1]<y+h;
    }
    @Override protected boolean panelCursor() {
        target=Target.NONE;
        hoverPattern=-1;
        var m=Picking.mouseGui();
        if (!in(m,panelX,panelY,W,H)) return false;
        if (in(m,panelX+W-20,panelY+12,16,16)) target=Target.UPLOAD;
        else if (in(m,panelX+4,panelY+14,W-28,14)) target=Target.URL;
        else if (in(m,panelX+W-58,panelY+54,54,18)) target=Target.ETCH;
        else for (int i=0;i<PATTERNS;i++) if (in(m,patternX(i),panelY+55,16,16)) { target=Target.PATTERN; hoverPattern=i; }
        return true;
    }
    private int patternX(int i) { return panelX+4+i*18; }

    @Override protected boolean panelClick(int button) {
        if (target==Target.NONE) {
            var m=Picking.mouseGui();
            return in(m,panelX,panelY,W,H); // swallow clicks on the panel background
        }
        if (button!=0) return true;
        var mc=Minecraft.getInstance();
        var menu=menu();
        switch (target) {
            case URL -> {
                sound(SoundEvents.UI_BUTTON_CLICK.value(),.3f,1.2f);
                SceneScreen.edit(url,32767,this::setUrl);
            }
            case UPLOAD -> pressUpload();
            case PATTERN -> {
                if (menu!=null && mc.gameMode!=null && hoverPattern>=0 && menu.getLabelIndex()!=hoverPattern) {
                    // Same button id Etched's screen sends; the server keeps the finished lookup (phase 8b).
                    mc.gameMode.handleInventoryButtonClick(menu.containerId,hoverPattern);
                    sound(SoundEvents.UI_LOOM_SELECT_PATTERN,.5f,1f);
                }
            }
            case ETCH -> {
                if (canEtch()) {
                    var current=status();
                    submitted=true;
                    submittedAt=Util.getMillis();
                    submittedStatus=current;
                    // The server checks it, takes the inputs and closes the menu, which ends the scene;
                    // the player then watches the in-world etching animation.
                    EtchNet.submit(current);
                    sound(SoundEvents.UI_BUTTON_CLICK.value(),.4f,.9f);
                } else deny();
            }
            default -> {}
        }
        return true;
    }

    @Override public boolean keyPressed(int key) {
        // Ctrl+V pastes a link straight away (GLFW_KEY_V).
        if (key==86 && Screen.hasControlDown() && SceneScreen.editing()==null) {
            setUrl(Minecraft.getInstance().keyboardHandler.getClipboard());
            return true;
        }
        return false;
    }

    @Override public void renderScreen(GuiGraphics g,Font font,float presence) {
        var menu=menu();
        if (menu==null || presence<.02f || outro()) { panelX=panelY=-1000; return; }
        int w=g.guiWidth(), h=g.guiHeight();
        panelX=w-W-10;
        panelY=Math.max(h/5,(h-H)/2);
        int a=Math.round(presence*255)<<24;
        int x=panelX, y=panelY;
        g.fill(x,y,x+W,y+H,(Math.round(presence*.72f*255)<<24)|0x14100c);
        g.fill(x,y+H-1,x+W,y+H,(Math.round(presence*.25f*255)<<24)|0xffffff);
        g.drawString(font,Component.translatable("etched_plus.cinematic.title"),x+4,y+3,a|0xffe1af,false);

        // Link box
        boolean editing=SceneScreen.editing()!=null;
        g.fill(x+4,y+14,x+W-24,y+28,(target==Target.URL?0x40ffffff:0x30000000)&0x00ffffff|((Math.round(presence*.8f*255))<<24));
        String line=url.isBlank()?Component.translatable("etched_plus.cinematic.url").getString():url;
        if (editing) line=SceneScreen.editing();
        line=font.plainSubstrByWidth(line,W-34);
        g.drawString(font,line,x+7,y+17,a|(url.isBlank()&&!editing?0x9a8f80:0xffffff),false);

        // Upload button (same sprite as the screen's compact button; becomes "cancel" while uploading)
        boolean upActive=uploadActive();
        RenderSystem.enableBlend();
        g.setColor(1,1,1,presence);
        g.blit(GUI,x+W-20,y+12,56,!upActive?32:target==Target.UPLOAD?16:0,16,16,128,128);
        g.setColor(1,1,1,1);
        RenderSystem.disableBlend();

        // Status strip, same wording as the screen panel
        var stage=stage();
        hint=missing(stage);
        var shown=EtchLayout.displayStage(stage,hint);
        var status=status();
        String key=shown==Stage.IDLE && !url.isBlank() ? hint : shown.name().toLowerCase(Locale.ROOT);
        int up=com.chenjin.etchedplus.client.UploadClient.uploadPercent();
        int value=up>=0?up:status==null?0:status.value();
        if (up!=-1 && shown==Stage.DOWNLOADING) key="uploading";
        var upFail=uploadFailure();
        if (up==-1 && upFail!=null) status=null; // an upload failure replaces any lookup status
        String text=msg(key,value).getString();
        int color=0xffe1af;
        if (shown==Stage.READY && status!=null) {
            int s=status.seconds();
            String duration=s<0?"--:--":String.format(Locale.ROOT,"%d:%02d",s/60,s%60);
            text+=" "+status.title()+" - "+status.artist()+" ("+duration+", "
                    +msg(status.source().name().toLowerCase(Locale.ROOT)).getString()+")";
            color=0x9fffc5;
        } else if (shown==Stage.FAILED) {
            if (upFail!=null && !upFail.getString().isBlank()) text=upFail.getString();
            else if (status!=null && !status.reason().getString().isBlank()) text=status.reason().getString();
            color=0xff9090;
        }
        text=text.replace('\n',' ').replace('\r',' ');
        if (font.width(text)>W-8) text=font.plainSubstrByWidth(text,W-8-font.width("…"))+"…";
        g.drawString(font,text,x+4,y+32,a|color,false);
        if (shown==Stage.DOWNLOADING) {
            g.fill(x+4,y+44,x+W-4,y+46,a|0x2a231d);
            g.fill(x+4,y+44,x+4+Math.max(0,Math.min(100,value))*(W-8)/100,y+46,a|0xffbf61);
        } else if (shown==Stage.RESOLVING || shown==Stage.QUEUED || shown==Stage.VERIFYING) {
            int dot=(int)(Util.getMillis()/150%((W-8)/4));
            g.fill(x+4+dot*4,y+44,x+8+dot*4,y+46,a|0xffbf61);
        }

        // Label styles, drawn like Etched's own screen
        int selected=menu.getLabelIndex();
        var label=slot(1);
        boolean labels=!slot(0).isEmpty() && !label.isEmpty();
        int primary=0xffffff, secondary=0xffffff;
        if (label.getItem() instanceof MusicLabelItem) primary=secondary=MusicLabelItem.getLabelColor(label);
        else if (label.getItem() instanceof ComplexMusicLabelItem) {
            primary=ComplexMusicLabelItem.getPrimaryColor(label);
            secondary=ComplexMusicLabelItem.getSecondaryColor(label);
        }
        var patterns=EtchedMusicDiscItem.LabelPattern.values();
        for (int i=0;i<Math.min(PATTERNS,patterns.length);i++) {
            int px=patternX(i), py=y+55;
            int frame=i==selected?0xffffbf61:i==hoverPattern?0xffffffff:0x60ffffff;
            g.fill(px-1,py-1,px+17,py+17,(frame&0x00ffffff)|((Math.round(presence*((frame>>>24)/255f)*255))<<24));
            g.fill(px,py,px+16,py+16,(Math.round(presence*.8f*255)<<24)|0x2a231d);
            if (!labels) continue;
            var pattern=patterns[i];
            var textures=pattern.getTextures();
            RenderSystem.enableBlend();
            tint(pattern.isColorable()?primary:0xffffff,presence);
            g.blit(textures.getLeft(),px+1,py+1,14,14,1,1,14,14,16,16);
            if (!pattern.isSimple()) {
                tint(pattern.isColorable()?secondary:0xffffff,presence);
                g.blit(textures.getRight(),px+1,py+1,14,14,1,1,14,14,16,16);
            }
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.disableBlend();
        }

        if (target==Target.UPLOAD) {
            String tip=Component.translatable(uploading()?"etched_plus.upload.cancel"
                    :upActive?"etched_plus.upload.title":"etched_plus.upload.disabled").getString();
            g.drawString(font,tip,x+4,y+H+3,a|0xd0d0d0,true);
        }

        // Etch button (same sprite as the screen panel)
        if (com.chenjin.etchedplus.EtchCompat.etchingClient()) {
            boolean active=canEtch();
            int bx=x+W-58, by=y+54;
            int frame=!active?0:target==Target.ETCH?2:1;
            RenderSystem.enableBlend();
            g.setColor(1,1,1,presence);
            g.blit(GUI,bx,by,0,frame*18,54,18,128,128);
            g.setColor(1,1,1,1);
            RenderSystem.disableBlend();
            String button=msg("button").getString();
            g.drawString(font,button,bx+18+(32-font.width(button))/2,by+5,a|(active?0xffffff:0xd0d0d0),true);
            if (target==Target.ETCH && !active)
                g.drawString(font,msg(hint).getString(),x+4,y+H+3,a|0xd0d0d0,true);
        }
    }
    private static void tint(int rgb,float alpha) {
        RenderSystem.setShaderColor((rgb>>16&255)/255f,(rgb>>8&255)/255f,(rgb&255)/255f,alpha);
    }

    @Override public void onEnd() {
        super.onEnd();
        ended=true;
        submitted=false;
        submittedStatus=null;
        target=Target.NONE;
        EtchPanel.forgetLatest();
    }
}
