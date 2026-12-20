package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.chenjin.etchedplus.EtchRules.Stage;
import gg.moonflower.etched.common.blockentity.RadioBlockEntity;
import gg.moonflower.etched.common.menu.RadioMenu;
import gg.moonflower.etched.common.network.EtchedMessages;
import gg.moonflower.etched.common.network.play.ServerboundSetUrlPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.lang.ref.WeakReference;
import java.util.Objects;

@Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
public final class RadioClient {
    public record Status(String input,Stage stage,int value,Component reason,boolean online) {}
    private static final Status IDLE=new Status("",Stage.IDLE,0,Component.empty(),false);
    private static Connection connection;
    private static boolean enabled;
    private static WeakReference<RadioMenu> owner=new WeakReference<>(null);
    private static BlockPos position;
    private static int serial,expected;
    private static long awaitingReply;
    private static Status latest=IDLE;
    private RadioClient() {}

    @SubscribeEvent public static void login(ClientPlayerNetworkEvent.LoggingIn event) {
        connection=event.getConnection();
        enabled=false;
        RadioNet.receive=RadioClient::receive;
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        connection=null;
        enabled=false;
        owner.clear();
        latest=IDLE;
        position=null;
    }
    private static RadioMenu current() {
        var player=Minecraft.getInstance().player;
        return player!=null && player.containerMenu instanceof RadioMenu menu ? menu : null;
    }
    private static void receive(Connection peer,Object packet) {
        if (connection!=peer) return;
        if (packet instanceof RadioNet.Enabled) { enabled=true; return; }
        var menu=current();
        if (menu==null) return;
        if (packet instanceof RadioNet.Open p && p.menu()==menu.containerId) {
            position=p.pos();
            if (owner.get()!=menu) {
                owner=new WeakReference<>(menu);
                latest=IDLE;
                awaitingReply=0;
                expected=0; // server snapshot and subsequent updates for a reopened menu
            }
        }
        if (packet instanceof RadioNet.Update p && p.menu()==menu.containerId && owner.get()==menu && p.serial()==expected) {
            awaitingReply=0;
            latest=new Status(p.jobUrl().isEmpty() ? latest.input() : p.jobUrl(),p.stage(),p.value(),p.reason(),p.online());
        }
    }
    public static boolean channelPresent() {
        return RadioNet.enhanced(RadioNet.present(connection),enabled,
                EtchCompat.radio() && EtchCompat.supported("RadioScreenMixin"));
    }
    public static BlockPos position() { return current()!=null && current()==owner.get() ? position : null; }
    public static Status status(BlockPos radio) {
        // The connection gate drops excess packets before they reach the server thread.
        if (awaitingReply!=0 && System.nanoTime()-awaitingReply>10_000_000_000L && latest.stage()==Stage.RESOLVING) {
            awaitingReply=0;
            latest=new Status(latest.input(),Stage.FAILED,0,Component.translatable("etched_plus.radio.retry"),false);
        }
        BlockPos pos=position();
        return pos!=null && (radio==null || radio.equals(pos)) ? latest : IDLE;
    }
    public static String displayUrl(BlockPos radio) {
        var level=Minecraft.getInstance().level;
        BlockPos pos=radio==null ? position() : radio;
        if (level==null || pos==null || !(level.getBlockEntity(pos) instanceof RadioBlockEntity be)) return null;
        if (channelPresent() && EtchCompat.radio() && be instanceof RadioNet.Original o && !o.etchedPlus$source().isEmpty()
                && PlusSource.matches(be.getUrl())) return o.etchedPlus$source();
        return Objects.toString(be.getUrl(),"");
    }
    public static boolean submit(BlockPos radio,String input) {
        RadioMenu menu=current();
        if (menu==null || input==null) return false;
        if (!channelPresent()) {
            EtchedMessages.PLAY.sendToServer(new ServerboundSetUrlPacket(input));
            return true;
        }
        if (position()==null || !position().equals(radio)) return false;
        if (++serial==0) ++serial;
        expected=serial;
        if (!RadioNet.fits(input)) {
            latest=new Status(input,Stage.FAILED,0,Component.translatable("etched_plus.radio.long"),false);
            awaitingReply=0;
            return false;
        }
        latest=new Status(input,Stage.RESOLVING,0,Component.empty(),new OnlineSource().isValidUrl(input));
        awaitingReply=System.nanoTime();
        RadioNet.submit(new RadioNet.Submit(menu.containerId,serial,input));
        return true;
    }
    public static void uploadInto(BlockPos radio) {
        RadioMenu menu=current();
        if (menu==null || !channelPresent() || !UploadClient.available() || UploadClient.busy()) return;
        var screen=Minecraft.getInstance().screen;
        int started=serial;
        UploadClient.start(url->{
            if (screen==null || screen!=Minecraft.getInstance().screen || menu!=current() || serial!=started || !channelPresent()) return false;
            submit(radio,url);
            // Submission is asynchronous. Keep a copyable link even if the acknowledgement never arrives.
            return false;
        });
    }
}
