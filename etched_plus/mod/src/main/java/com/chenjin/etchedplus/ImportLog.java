package com.chenjin.etchedplus;

import com.mojang.logging.LogUtils;
import java.net.URI;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class ImportLog {
    final long start=System.nanoTime();
    private final Deque<String> tail=new ArrayDeque<>();
    private boolean reported;
    volatile String exit="n/a";
    volatile boolean extractor, definitive;
    /** YouTube lookup without a JS runtime. */
    volatile boolean plain;
    volatile boolean forbidden;
    /** Give up a download that cannot finish in time, because a new lookup may get a faster server. */
    volatile boolean hurry, slow;
    /** Another lookup follows a failed one. */
    volatile boolean again;

    static String redact(String line) {
        if (line.indexOf('\t')>=0 && line.chars().filter(c->c=='\t').count()>=6) return "[redacted]";
        String clean=line.replaceAll("\\p{Cc}"," ").replaceAll("(?i)https?://\\S+","[url]")
                .replaceAll("\\?\\S+","[query]");
        if (clean.matches("(?i).*(cookie|token|authorization|bearer|password|passwd|api[-_]?key|sessionid|sessdata|\\bsid\\b|\\bsapisid\\b|\\bsecret\\b|\\bauth\\b|\\bsig(nature)?\\s*[=:]|\\bsession\\b).*"))
            return "[redacted]";
        return clean.substring(0,Math.min(400,clean.length()));
    }
    synchronized void line(String line) {
        if (line.isBlank()) return;
        String s=line.toLowerCase(Locale.ROOT);
        if (s.contains("http error 403")) forbidden=true;
        if (s.contains("error:")) definitive|=Fallbacks.definitive(s);
        if (s.contains("error: [youtube") || s.contains("sign in to confirm") || s.contains("requested format")
                || s.contains("nsig") || s.contains("signature extraction") || s.contains("extractor error")
                || s.contains("unable to extract") || s.contains("challenge solving")) extractor=true;
        if (tail.size()==5) tail.removeFirst();
        tail.addLast(redact(line));
    }
    synchronized String detail() { return String.join(" | ",tail); }
    synchronized boolean failed(OnlineLink link,String key) {
        if (reported || "cancelled".equals(key)) return false;
        reported=true;
        String host=link==null?"unknown":link.url().isEmpty()?"youtube.com":URI.create(link.url()).getHost();
        LogUtils.getLogger().warn("Online import failed host={} id={} reason={} exit={} elapsed={}ms stderr={}",
                host,link==null?"-":link.id().replace("?p=",":part="),key,exit,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start),detail());
        return true;
    }
}
