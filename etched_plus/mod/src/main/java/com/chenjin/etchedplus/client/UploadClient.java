package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.chenjin.etchedplus.UploadNetwork.*;
import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import gg.moonflower.etched.client.screen.EtchingScreen;
import static com.chenjin.etchedplus.EtchLayout.UPLOAD;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

@Mod.EventBusSubscriber(modid="etched_plus", value=Dist.CLIENT)
public final class UploadClient {
    static final ResourceLocation TEXTURE = new ResourceLocation("etched_plus","textures/gui/upload.png");
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        var t = new Thread(r,"Etched Plus upload");
        t.setDaemon(true);
        return t;
    });
    private static final java.util.concurrent.atomic.AtomicBoolean CHOOSER_BUSY = new java.util.concurrent.atomic.AtomicBoolean();
    private static final long CHOOSER_TIMEOUT_MINUTES = 5;
    private static Connection connection;
    private static Limits limits;
    private static volatile UploadClient current;
    private static long serial;

    private final Connection target = connection;
    private final long id = ++serial;
    private final Limits policy = limits;
    private final java.lang.ref.WeakReference<net.minecraft.world.inventory.AbstractContainerMenu> originMenu;
    // The etching screen the upload was started from; it may sit under a GUI layer (ToolsScreen) when the upload ends.
    private final java.lang.ref.WeakReference<EtchingScreen> originScreen;
    private final BlockingQueue<Reply> replies = new ArrayBlockingQueue<>(16);
    private volatile int percent;
    private volatile boolean started;
    private volatile Process chooserProcess;
    // Receives the finished upload's link (client thread); returns false if nobody wants it any more
    // (then the link is shown in chat). null = the normal screen's behaviour (fill its field / chat).
    private final java.util.function.Predicate<String> callback;
    private static volatile Component failure;

    private UploadClient(java.util.function.Predicate<String> callback) {
        this.callback = callback;
        var screen = Minecraft.getInstance().screen;
        this.originMenu = callback == null && screen instanceof EtchingScreen etching
                ? new java.lang.ref.WeakReference<>(etching.getMenu()) : null;
        this.originScreen = originMenu != null ? new java.lang.ref.WeakReference<>((EtchingScreen)screen) : null;
    }

    /** Etching screen whose field should get the link: the top screen, or the origin screen under a GUI layer
     *  while the player still has the same menu open; null when the menu was closed or replaced. */
    private EtchingScreen fieldOwner(Minecraft mc) {
        if (originMenu == null) return null;
        var menu = originMenu.get();
        if (menu == null) return null;
        if (mc.screen instanceof EtchingScreen top) return top.getMenu() == menu && field(top) != null ? top : null;
        var origin = originScreen == null ? null : originScreen.get();
        return origin != null && origin.getMenu() == menu && mc.player != null && mc.player.containerMenu == menu
                && field(origin) != null ? origin : null;
    }

    // ---- entry points shared by the screen button and the Cinematic scene -----------------
    public static boolean available() {
        var l = limits;
        return l != null && l.enabled() && !l.formats().isEmpty();
    }
    public static boolean busy() { return current != null; }
    /** Last upload failure (cleared when a new upload starts or succeeds); null if none. */
    public static Component failure() { return failure; }
    public static void cancelCurrent() { var c = current; if (c != null) c.cancel(); }
    /** Pick file → validate → chunked upload; onUrl gets the uploaded link on the client thread. */
    public static void start(java.util.function.Predicate<String> onUrl) {
        if (current != null || CHOOSER_BUSY.get() || limits == null || !limits.enabled()) return;
        failure = null;
        EtchPanel.upload(null);
        current = new UploadClient(onUrl);
        WORK.execute(current::run);
    }

    private static MutableComponent msg(String key, Object... args) {
        return Component.translatable("etched_plus.upload."+key,args);
    }

    @SubscribeEvent public static void login(ClientPlayerNetworkEvent.LoggingIn e) {
        connection = e.getConnection();
        UploadNetwork.receiver = (c,p) -> {
            if (connection != c) return;
            if (p instanceof Limits l) limits = l;
            if (p instanceof Reply r && current != null && r.id() == current.id) current.replies.offer(r);
        };
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        if (current != null) current.cancel();
        connection = null;
        limits = null;
        failure = null;
        EtchPanel.upload(null);
    }

    static EditBox field(EtchingScreen screen) {
        for (var child : screen.children())
            if (child instanceof EditBox box && box.getX() == screen.getGuiLeft()+11
                    && box.getY() == screen.getGuiTop()+25) return box;
        return null;
    }

    @SubscribeEvent public static void init(ScreenEvent.Init.Post e) {
        if (e.getScreen() instanceof EtchingScreen screen && field(screen) != null) {
            boolean compact=com.chenjin.etchedplus.EtchCompat.etchingClient();
            int left=screen.getGuiLeft();
            e.addListener(new UploadButton(left+(compact?UPLOAD.x():left>=80?-24:178),
                    screen.getGuiTop()+(compact?UPLOAD.y():24),compact));
        }
    }

    @SubscribeEvent public static void closing(ScreenEvent.Closing e) {
        if (e.getScreen() instanceof EtchingScreen && current != null)
            toast(msg("continuing",current.percent));
    }

    private static void toast(Component message) {
        if (Config.bool(Config.TOASTS)) SystemToast.add(Minecraft.getInstance().getToasts(),
                SystemToast.SystemToastIds.PERIODIC_NOTIFICATION, msg("title"), message);
    }

    static class UploadButton extends AbstractButton {
        private Limits last;
        private boolean busy;
        private final boolean compact;
        UploadButton(int x,int y,boolean compact) {
            super(x,y,compact?UPLOAD.w():20,compact?UPLOAD.h():18,msg("title"));
            this.compact=compact;
            refresh();
        }
        private void refresh() {
            busy = current != null;
            last = limits;
            active = busy || last != null && last.enabled() && !last.formats().isEmpty();
            setMessage(msg(busy ? "cancel" : "title"));
            var tip = msg(busy ? "cancel" : active ? "title" : "disabled");
            if (last != null) tip.append("\n").append(msg("limits", String.join(", ",last.formats()),last.max()/Config.MB));
            setTooltip(Tooltip.create(tip));
        }
        @Override public void onPress() {
            if (current != null) current.cancel();
            else start(null);
        }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float tick) {
            if (last != limits || busy != (current != null)) refresh();
            int x = getX(), y = getY();
            if (compact) {
                g.blit(EtchPanel.GUI,x,y,56,!active?32:isHoveredOrFocused()?16:0,16,16,128,128);
                return;
            }
            g.blit(TEXTURE,x,y,0,!active ? 36 : isHoveredOrFocused() ? 18 : 0,20,18,64,64);
            if (current != null && !com.chenjin.etchedplus.EtchCompat.etchingClient()) {
                int pct = current.percent;
                g.blit(TEXTURE,x,y+21,20,0,40,5,64,64);
                g.blit(TEXTURE,x,y+21,20,5,pct*40/100,5,64,64);
                g.drawCenteredString(Minecraft.getInstance().font,pct+"%",x+20,y+29,0xffffff);
            }
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }

    private static String readLimited(InputStream in, int maxBytes) throws IOException {
        var out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() < maxBytes) out.write(buf, 0, Math.min(n, maxBytes - out.size()));
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static void closeQuietly(Closeable stream) {
        if (stream == null) return;
        try { stream.close(); }
        catch (IOException ignored) {}
    }

    private String choose() throws Exception {
        if (current != this) return null;
        if (!CHOOSER_BUSY.compareAndSet(false, true)) return null;
        try {
            if (current != this) return null;
            var formats = policy.formats().stream().filter(f -> f.matches("[a-z0-9]{1,10}")).toList();
            if (formats.isEmpty()) throw new IOException();
            if (net.minecraft.Util.getPlatform() == net.minecraft.Util.OS.OSX) {
                // Run the native chooser on a separate process's main thread, never on the render thread.
                var args = new ArrayList<>(List.of("/usr/bin/osascript","-e","on run extensionsList",
                        "-e","return POSIX path of (choose file of type extensionsList)","-e","end run","--"));
                args.addAll(formats);
                Process process = new ProcessBuilder(args).start();
                chooserProcess = process;
                if (current != this) {
                    process.destroyForcibly();
                    closeQuietly(process.getInputStream());
                    closeQuietly(process.getErrorStream());
                    chooserProcess = null;
                    return null;
                }
                var outFuture = CompletableFuture.supplyAsync(() -> {
                    try { return readLimited(process.getInputStream(), 16 * 1024); }
                    catch (IOException e) { return ""; }
                });
                var errFuture = CompletableFuture.supplyAsync(() -> {
                    try { return readLimited(process.getErrorStream(), 16 * 1024); }
                    catch (IOException e) { return ""; }
                });
                try {
                    if (!process.waitFor(CHOOSER_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                        process.destroyForcibly();
                        return null;
                    }
                    if (current != this) return null;
                    String path = outFuture.get(2, TimeUnit.SECONDS).stripTrailing();
                    if (process.exitValue() != 0) {
                        if (errFuture.get(2, TimeUnit.SECONDS).contains("-128")) return null;
                        throw new IOException();
                    }
                    return path;
                } finally {
                    closeQuietly(process.getInputStream());
                    closeQuietly(process.getErrorStream());
                    if (process.isAlive()) process.destroyForcibly();
                    chooserProcess = null;
                    outFuture.cancel(true);
                    errFuture.cancel(true);
                }
            }
            try (var stack = MemoryStack.stackPush()) {
                var filters = stack.mallocPointer(formats.size());
                for (var f : formats) filters.put(stack.UTF8("*."+f));
                filters.flip();
                return TinyFileDialogs.tinyfd_openFileDialog("Etched Plus", "", filters,"Audio",false);
            }
        } finally {
            CHOOSER_BUSY.set(false);
        }
    }

    public static int uploadPercent() {
        var upload=current;
        return upload==null ? -1 : !upload.started ? -2 : upload.verifying ? 100 : upload.percent;
    }
    private volatile boolean verifying;

    private void cancel() {
        current = null;
        Process proc = chooserProcess;
        if (proc != null) proc.destroyForcibly();
        if (started) Network.upload(target,new Cancel(id));
        replies.offer(new Reply(id,-1,"Cancelled"));
    }

    private void run() {
        try {
            if (current != this) return;
            String selected = choose();
            if (selected == null || current != this) { finish(null,null); return; }
            Path file = Path.of(selected);
            String name = file.getFileName().toString();
            int dot = name.lastIndexOf('.');
            if (name.length()>255 || dot<=0 || !policy.formats().contains(name.substring(dot+1).toLowerCase(Locale.ROOT))) {
                finish(msg("extension"),null); return;
            }
            long size = Files.size(file);
            if (!Files.isRegularFile(file) || size<=0 || size>policy.max() || size>AudioFiles.MAX) {
                finish(msg("size",policy.max()/Config.MB),null); return;
            }
            var sniff = AudioFormatSniffer.sniff(file);
            if (!sniff.supported() || !policy.formats().contains(sniff.format().extension)) {
                finish(msg("format",sniff.supported() ? sniff.format().extension : sniff.reason()),null); return;
            }
            String hash = AudioFiles.copyAndHash(file,OutputStream.nullOutputStream(),policy.max());
            Minecraft.getInstance().execute(() -> {
                if (current != this) return;
                started = true;
                Network.upload(target,new Begin(id,name,size,hash));
            });
            try (var input = Files.newInputStream(file)) {
                long sent = 0;
                while (current == this) {
                    Reply r = replies.poll(70,TimeUnit.SECONDS);
                    if (current != this) return;
                    if (r == null) { finish(msg("timeout"),null); return; }
                    if (r.offset()<0) { finish(msg("failed",r.message()),null); return; }
                    if (!r.message().isEmpty()) {
                        if (!new PlusSource().isValidUrl(r.message())) throw new IOException();
                        finish(msg("done"),r.message());
                        return;
                    }
                    if (r.offset()>sent) throw new IOException();
                    percent = (int)(100*r.offset()/size);
                    // At most eight packets outstanding. Pace even loopback connections.
                    while (sent<size && sent-r.offset()<8L*Network.UPLOAD_BYTES && current==this) {
                        int n = (int)Math.min(Network.UPLOAD_BYTES,size-sent);
                        byte[] bytes = input.readNBytes(n);
                        if (bytes.length!=n) throw new EOFException();
                        Network.upload(target,new Part(new AudioChunk(id,hash,size,sent,bytes)));
                        sent += n;
                        verifying = sent==size;
                        Thread.sleep(10);
                    }
                }
            }
        } catch (Exception | LinkageError ex) {
            com.mojang.logging.LogUtils.getLogger().warn("File selection or upload failed",ex);
            finish(msg("io"),null);
        }
    }

    private void finish(Component message,String url) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (current != this) return;
            if (connection != target) {
                current = null;
                return;
            }
            if (url == null) cancel();
            else current = null;
            EtchPanel.upload(url==null ? message : null);
            failure = url==null ? message : null;
            if (message == null) return;
            toast(message);
            boolean handled = false;
            if (url != null && callback != null) {
                try { handled = callback.test(url); } catch (RuntimeException | LinkageError ex) {
                    com.mojang.logging.LogUtils.getLogger().warn("Upload callback failed",ex);
                }
            }
            if (handled) {
                // the caller (Cinematic scene) took the link
            } else if (url != null && callback == null && fieldOwner(mc) != null) {
                field(fieldOwner(mc)).setValue(url);
            } else if (url != null) {
                mc.gui.getChat().addMessage(msg("copy").append(" ").append(Component.literal(url)
                        .withStyle(s -> s.withUnderlined(true).withColor(0x65caff)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD,url)))));
            } else {
                mc.gui.getChat().addMessage(message);
                mc.gui.setOverlayMessage(message,false);
            }
        });
    }
}
