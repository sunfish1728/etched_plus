package com.chenjin.etchedplus.client;

import java.io.IOException;

public final class WindowCheck {
    public static void run() throws Exception {
        var window = new DownloadWindow();
        for (long i=1;i<=5;i++) window.enqueue(i);
        for (long i=1;i<=4;i++) assert window.next()==i;
        assert window.next()==null && !window.active(5);
        long max = 100L<<20;
        window.reserve(1,max,max);
        window.reserve(2,max,max);
        window.reserve(3,56L<<20,max);
        try { window.reserve(4,1,max); throw new AssertionError("Exceeded 256 MiB"); }
        catch (IOException expected) {}
        window.remove(2);
        assert window.next()==5;
        window.reserve(5,max,max);
    }
}
