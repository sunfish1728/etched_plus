package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.EtchLayout.Rect;
import com.chenjin.etchedplus.client.LibraryLayout.View;
import com.chenjin.etchedplus.client.SongLibrary.*;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import static com.chenjin.etchedplus.client.LibraryLayout.*;

/**
 * Songs already stored on the server, pushed as a Forge GUI layer above the etching table or radio (the menu stays open).
 * Choosing one closes the layer and hands its URL to the opener, which puts it into its URL field.
 */
public final class LibraryScreen extends Screen {
    static final ResourceLocation TEX=new ResourceLocation("etched_plus","textures/gui/library.png");
    private final Consumer<String> target;
    private final Map<AbstractWidget,String> tips=new HashMap<>();
    private final List<Row> rows=new ArrayList<>();
    private EditBox search;
    private Turn prev,next;
    private Close close;
    private Button retry;
    private int left,top,page;
    private String query="";
    private Scope scope=Scope.ALL;
    private boolean opened;
    /** When the typed text is sent; 0 = nothing pending. */
    private long sendAt;
    private long busySince,turned;
    private double wheel;
    private Snapshot seen;
    /** Closing by mouse waits for the button release, so the menu below does not receive it with a carried item. */
    private Runnable leaving;

    private LibraryScreen(Consumer<String> target) {
        super(ui("title"));
        this.target=target;
    }

    static MutableComponent ui(String key,Object... args) { return Component.translatable("etched_plus.library.ui."+key,args); }

    static void open(Consumer<String> target) { Minecraft.getInstance().pushGuiLayer(new LibraryScreen(target)); }

    @Override protected void init() {
        left=(width-W)/2;
        top=Math.max(0,(height-H)/2);
        tips.clear();
        rows.clear();
        search=new EditBox(font,left+SEARCH.x()+15,top+SEARCH.y()+4,SEARCH.w()-19,10,search,ui("search"));
        search.setBordered(false);
        search.setMaxLength(MAX_QUERY);
        search.setTextColor(0xffffff);
        search.setValue(query);
        search.setResponder(this::typed);
        addRenderableWidget(search);
        addRenderableWidget(new ScopeButton(ALL,Scope.ALL));
        addRenderableWidget(new ScopeButton(MINE,Scope.MINE));
        for (int i=0;i<ROWS;i++) rows.add(addRenderableWidget(new Row(i)));
        retry=addRenderableWidget(Button.builder(ui("retry"),b->request()).bounds(left+W/2-40,top+LIST.y()+94,80,18).build());
        prev=addRenderableWidget(new Turn(PREV,-1));
        next=addRenderableWidget(new Turn(NEXT,1));
        close=addRenderableWidget(new Close());
        setInitialFocus(search);
        if (!opened) {
            opened=true;
            request();
        }
        refresh();
    }

    // ---- requests ----

    private void typed(String value) {
        if (value.equals(query)) return;
        query=value;
        page=0;
        sendAt=Util.getMillis()+DEBOUNCE_MS;
    }

    private void request() {
        sendAt=0;
        SongLibrary.search(query.strip(),scope,page);
        refresh();
    }

    private void turn(int delta) {
        var s=SongLibrary.snapshot();
        if (sendAt!=0 || s.state()!=State.READY && s.state()!=State.LOADING) return;
        int to=LibraryLayout.turn(page,delta,s.pages());
        if (to==page) return;
        page=to;
        request();
    }

    private void choose(Song song) {
        minecraft.popGuiLayer();
        target.accept(song.url());
    }

    private boolean loading() { return sendAt!=0 || SongLibrary.snapshot().state()==State.LOADING; }

    @Override public void tick() {
        search.tick();
        if (sendAt!=0 && Util.getMillis()>=sendAt) request();
        else refresh();
    }

    private View view(Snapshot s) { return LibraryLayout.view(s.state(),!s.songs().isEmpty(),query,scope); }

    private void refresh() {
        var s=SongLibrary.snapshot();
        boolean fresh=s!=seen;
        seen=s;
        if (fresh && s.state()==State.READY && sendAt==0) {
            page=s.page();
            // The list got shorter while this page was open.
            if (s.songs().isEmpty() && s.pages()>0 && page>=s.pages()) {
                page=s.pages()-1;
                request();
                return;
            }
        }
        boolean loading=loading();
        if (!loading) busySince=0;
        else if (busySince==0) busySince=Util.getMillis();
        var view=view(s);
        int shown=0;
        for (Row row:rows) {
            row.update(view==View.ROWS?song(s.songs(),row.index):null,!loading);
            if (row.visible) shown++;
        }
        int focused=focusedRow();
        if (focused>=shown && !loading) setFocused(shown==0?search:rows.get(shown-1));
        boolean paged=sendAt==0 && (view==View.ROWS || view==View.LOADING);
        prev.active=paged && page>0;
        next.active=paged && page<s.pages()-1;
        retry.visible=view==View.FAILED;
        if (fresh && !loading) minecraft.getNarrator().sayNow(view==View.ROWS
                ?ui("narrate.results",s.total(),page+1,Math.max(1,s.pages())):message(view));
    }

    private void tip(AbstractWidget b,Component text,Component narration) {
        String key=text.getString();
        if (!key.equals(tips.put(b,key))) b.setTooltip(Tooltip.create(text,narration));
    }

    // ---- keyboard and mouse ----

    private int focusedRow() { return getFocused() instanceof Row row?row.index:-1; }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        int row=focusedRow();
        boolean typing=getFocused()==search;
        switch (key) {
            case GLFW.GLFW_KEY_DOWN -> {
                if (row<0 && !typing) break;
                if (row+1<ROWS && rows.get(row+1).visible) setFocused(rows.get(row+1));
                return true;
            }
            case GLFW.GLFW_KEY_UP -> {
                if (row<0 && !typing) break;
                setFocused(row>0?rows.get(row-1):search);
                return true;
            }
            case GLFW.GLFW_KEY_LEFT,GLFW.GLFW_KEY_RIGHT -> {
                if (row<0) break;
                turn(key==GLFW.GLFW_KEY_LEFT?-1:1);
                return true;
            }
            case GLFW.GLFW_KEY_PAGE_UP,GLFW.GLFW_KEY_PAGE_DOWN -> {
                turn(key==GLFW.GLFW_KEY_PAGE_UP?-1:1);
                return true;
            }
            case GLFW.GLFW_KEY_ENTER,GLFW.GLFW_KEY_KP_ENTER -> {
                if (!typing) break;
                if (sendAt!=0) request();
                return true;
            }
            case GLFW.GLFW_KEY_SPACE -> {
                // Space is text here. Leaving on it would also type a space into the field below.
                if (row>=0 || getFocused()==close) return true;
            }
            default -> {}
        }
        return super.keyPressed(key,scan,mods);
    }

    @Override public boolean charTyped(char c,int mods) {
        if (getFocused()!=search && SharedConstants.isAllowedChatCharacter(c)) {
            if (c==' ' && focusedRow()<0 && getFocused()!=close) return false; // Space pressed another button
            setFocused(search);
        }
        return super.charTyped(c,mods);
    }

    @Override public boolean mouseScrolled(double mx,double my,double delta) {
        if (delta*wheel<0) wheel=0;
        wheel+=delta;
        long now=Util.getMillis();
        if (Math.abs(wheel)>=1 && now-turned>=120) {
            turned=now;
            turn(wheel>0?-1:1);
            wheel=0;
        }
        return true;
    }

    @Override public boolean mouseReleased(double mx,double my,int button) {
        if (leaving!=null) {
            var run=leaving;
            leaving=null;
            run.run();
            return true;
        }
        return super.mouseReleased(mx,my,button);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.popGuiLayer(); }

    // ---- drawing ----

    private static Component message(View view) { return ui("view."+view.name().toLowerCase(Locale.ROOT)); }

    @Override public void render(GuiGraphics g,int mx,int my,float pt) {
        g.fillGradient(0,0,width,height,0x70101010,0x80101010);
        g.pose().pushPose();
        g.pose().translate(0,0,50);
        g.blit(TEX,left,top,0,0,W,H);
        g.drawString(font,ToolsScreen.ellipsize(font,title.getString(),TITLE.w()),left+TITLE.x(),top+TITLE.y(),0x404040,false);
        var s=SongLibrary.snapshot();
        var view=view(s);
        long now=Util.getMillis();
        boolean loading=loading();
        if (view!=View.ROWS) drawMessage(g,view,now);
        super.render(g,mx,my,pt);
        if (search.getValue().isEmpty()) g.drawString(font,ToolsScreen.ellipsize(font,ui("search.hint").getString(),
                search.getInnerWidth()-6),search.getX()+6,search.getY(),0x54482f,false);
        // Fast answers do not flicker.
        if (view==View.ROWS && loading && busySince!=0 && now-busySince>150)
            g.fill(left+LIST.x()+1,top+LIST.y()+1,left+LIST.x()+LIST.w()-1,top+LIST.y()+LIST.h()-1,0xa051493a);
        boolean counted=view==View.ROWS || view==View.EMPTY || view==View.EMPTY_MINE || view==View.NO_MATCH;
        int x=left+COUNT.x(),y=top+COUNT.y()+3;
        if (loading) {
            spinner(g,x,y,now);
            x+=10;
        }
        if (loading || counted) g.drawString(font,ToolsScreen.ellipsize(font,(loading?ui("loading"):ui(s.total()==1?"count.one":"count",s.total()))
                .getString(),COUNT.w()-(x-left-COUNT.x())),x,y,0x404040,false);
        if (view==View.ROWS) {
            String text=ToolsScreen.ellipsize(font,(page+1)+" / "+Math.max(page+1,s.pages()),PAGE.w());
            g.drawString(font,text,left+PAGE.x()+(PAGE.w()-font.width(text))/2,y,0x404040,false);
        }
        g.pose().popPose();
    }

    private static void spinner(GuiGraphics g,int x,int y,long now) {
        g.blit(ToolsScreen.SOURCES_TEX,x,y,40+(int)(now/120%8)*8,208,7,7);
    }

    private void drawMessage(GuiGraphics g,View view,long now) {
        // Plain background instead of the row lines.
        g.fill(left+LIST.x()+2,top+LIST.y()+2,left+LIST.x()+LIST.w()-1,top+LIST.y()+LIST.h()-1,0xff51493a);
        boolean bad=view==View.FAILED || view==View.OLD;
        var lines=font.split(message(view),LIST.w()-24);
        int y=top+LIST.y()+(view==View.FAILED?84:LIST.h()/2+6)-lines.size()*10,mid=left+W/2;
        if (view==View.LOADING) spinner(g,mid-3,y-12,now);
        else if (bad) g.blit(ToolsScreen.TEX,mid-4,y-13,32,176,9,9);
        for (var line:lines) {
            g.drawString(font,line,mid-font.width(line)/2,y,bad?0xff9090:0xffe1af,true);
            y+=10;
        }
    }

    // ---- widgets ----

    private static Component kind(Kind kind) { return ui("kind."+kind.name().toLowerCase(Locale.ROOT)); }

    /** One song: source icon, title and length, artist below. */
    private final class Row extends AbstractButton {
        final int index;
        private Song song;
        private String name="",artist="";

        Row(int index) {
            super(left+row(index).x(),top+row(index).y(),row(index).w(),row(index).h(),Component.empty());
            this.index=index;
            setTooltipDelay(400);
            visible=false;
        }

        void update(Song s,boolean ready) {
            visible=s!=null;
            active=visible && ready;
            if (s==null || s.equals(song)) return;
            song=s;
            name=clean(s.title());
            if (name.isEmpty()) name=ui("untitled").getString();
            artist=clean(s.artist());
            if (artist.isEmpty()) artist=ui("no_artist").getString();
            setMessage(Component.literal(name));
            var text=Component.literal(name).append("\n").append(artist).append("\n")
                    .append(ui("details",kind(s.kind()),LibraryLayout.length(s.seconds())));
            if (s.mine()) text.append("\n").append(ui("mine"));
            tip(this,text.append("\n").append(ui("use")),ui("use"));
        }

        @Override public void onPress() { choose(song); }
        @Override public void onClick(double mx,double my) {
            var picked=song;
            leaving=()->choose(picked);
        }

        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            int x=getX(),y=getY();
            boolean lit=active && isHoveredOrFocused();
            if (lit) g.fill(x+1,y+1,x+width,y+ROW_H-1,0x28ffffff);
            if (isFocused()) g.fill(x+1,y+1,x+2,y+ROW_H-1,0xffffc563);
            g.blit(TEX,x+4,y+3,136+song.kind().ordinal()*12,216,12,12);
            String time=LibraryLayout.length(song.seconds());
            int right=x+width-4-font.width(time);
            g.drawString(font,time,right,y+1,0xb8ab90,false);
            g.drawString(font,ToolsScreen.ellipsize(font,name,right-5-(x+20)),x+20,y+1,lit?0xffe7a8:0xffffff,true);
            g.drawString(font,ToolsScreen.ellipsize(font,artist,width-24),x+20,y+9,0xb8ab90,false);
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) {
            out.add(NarratedElementType.TITLE,ui("narrate.row",name,artist,kind(song.kind()),LibraryLayout.length(song.seconds())));
            out.add(NarratedElementType.POSITION,ui("narrate.position",index+1,(int)rows.stream().filter(r->r.visible).count()));
        }
    }

    private final class ScopeButton extends AbstractButton {
        private final Scope value;
        ScopeButton(Rect r,Scope value) {
            super(left+r.x(),top+r.y(),r.w(),r.h(),ui("scope."+value.name().toLowerCase(Locale.ROOT)));
            this.value=value;
            setTooltip(Tooltip.create(ui("scope."+value.name().toLowerCase(Locale.ROOT)+".tip")));
        }
        @Override public void onPress() {
            if (scope==value) return;
            scope=value;
            page=0;
            request();
        }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            boolean on=scope==value;
            g.blit(TEX,getX(),getY(),216,on?34:isHoveredOrFocused()?17:0,width,height);
            String text=ToolsScreen.ellipsize(font,getMessage().getString(),width-6);
            int x=getX()+(width-font.width(text))/2;
            g.drawString(font,text,x,getY()+4,on?0xffc563:0xffffff,true);
            if (on && isFocused() && minecraft.getLastInputType().isKeyboard())
                g.fill(x,getY()+13,x+font.width(text),getY()+14,0xffffc563);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) {
            out.add(NarratedElementType.TITLE,scope==value?ui("narrate.selected",getMessage()):getMessage());
        }
    }

    private final class Turn extends AbstractButton {
        private final int delta;
        Turn(Rect r,int delta) {
            super(left+r.x(),top+r.y(),r.w(),r.h(),ui(delta<0?"prev":"next"));
            this.delta=delta;
            setTooltip(Tooltip.create(getMessage()));
        }
        @Override public void onPress() { turn(delta); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            g.blit(TEX,getX(),getY(),(delta<0?48:90)+(!active?28:isHoveredOrFocused()?14:0),216,14,14);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }

    private final class Close extends AbstractButton {
        Close() {
            super(left+CLOSE.x(),top+CLOSE.y(),CLOSE.w(),CLOSE.h(),ToolsScreen.ui("close"));
            setTooltip(Tooltip.create(getMessage()));
        }
        @Override public void onPress() { onClose(); }
        @Override public void onClick(double mx,double my) { leaving=LibraryScreen.this::onClose; }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            g.blit(ToolsScreen.TEX,getX(),getY(),isHoveredOrFocused()?54:42,152,12,12);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }

    /** The 14x14 button in the title row of the etching table and the radio. */
    static final class Entry extends AbstractButton {
        private final BooleanSupplier usable;
        private final Consumer<String> target;
        private String tipKey;

        /** usable: the URL field below can be filled now; target: puts a URL into it. */
        Entry(int x,int y,BooleanSupplier usable,Consumer<String> target) {
            super(x,y,14,14,ui("title"));
            this.usable=usable;
            this.target=target;
            refresh();
        }
        private void refresh() {
            boolean on=SongLibrary.available();
            active=on && usable.getAsBoolean();
            String key=on?active?"entry.tip":"entry.locked":"view.old";
            if (key.equals(tipKey)) return;
            tipKey=key;
            setTooltip(Tooltip.create(Component.empty().append(ui("title")).append("\n").append(ui(key)),ui(key)));
        }
        @Override public void onPress() { LibraryScreen.open(target); }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float pt) {
            refresh();
            g.blit(TEX,getX(),getY(),!active?28:isHoveredOrFocused()?14:0,216,14,14);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
    }
}
