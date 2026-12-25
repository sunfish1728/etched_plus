package com.chenjin.etchedplus;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

record OnlineMedia(String id, String title, String artist, String format, String version, int seconds) {
    static final class Failure extends IOException {
        final String key;
        Failure(String key) { super(key); this.key = key; }
        Failure(String key, String detail) { super(detail); this.key = key; }
    }
    private static final Pattern PERCENT = Pattern.compile("^\\[download]\\s+(\\d{1,3})(?:\\.\\d+)?%");
    static int percent(String line) {
        var m = PERCENT.matcher(line);
        if (!m.find()) return -1;
        int n = Integer.parseInt(m.group(1));
        return n <= 100 ? n : -1;
    }
    static String error(String detail) {
        String s = detail.toLowerCase(Locale.ROOT);
        if (s.contains("country") || s.contains("region") || s.contains("geo-restricted")) return "region";
        if (s.contains("sign in") || s.contains("login") || s.contains("cookies") ||
                s.contains("403") || s.contains("412")) return "login";
        if (s.contains("timed out")) return "timeout";
        if (s.contains("requested format")) return "format";
        return "failed";
    }
    private static String value(JsonObject o, String key) {
        var v = o.get(key);
        return v == null || v.isJsonNull() ? "" : v.getAsString();
    }
    static String label(String s, String fallback) {
        s = s.replaceAll("\\p{Cc}", " ").strip();
        return s.isEmpty() ? fallback : s.substring(0,s.offsetByCodePoints(0,Math.min(128,s.codePointCount(0,s.length()))));
    }
    static OnlineMedia select(String json, int minutes) throws Failure {
        var o = JsonParser.parseString(json).getAsJsonObject();
        if ("true".equals(value(o,"is_live")) || Set.of("is_live","is_upcoming","post_live").contains(value(o,"live_status")))
            throw new Failure("live");
        if (Set.of("private","subscriber_only","premium_only").contains(value(o,"availability"))) throw new Failure("denied");
        double seconds = o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsDouble() : 0;
        if (!(seconds > 0)) throw new Failure("format");
        if (seconds > 60L*minutes) throw new Failure("long");
        String id = value(o,"id");
        if (id.isBlank() || !o.has("formats") || !o.get("formats").isJsonArray()) throw new Failure("format");
        String best = "";
        int rank = 0;
        // yt-dlp lists formats worst to best. Compare codec names exactly (40.29 is HE-AAC).
        for (var item : o.getAsJsonArray("formats")) {
            var f = item.getAsJsonObject();
            String fid = value(f,"format_id"), ext = value(f,"ext"), codec = value(f,"acodec");
            if (!value(f,"vcodec").equals("none") || !fid.matches("[A-Za-z0-9_-]+")
                    || "true".equals(value(f,"has_drm"))) continue;
            int priority = ext.equals("m4a") && codec.equals("mp4a.40.2") ? 2 :
                    codec.equals("opus") && Set.of("webm","ogg","opus").contains(ext) ? 1 : 0;
            if (priority > 0 && priority >= rank) { best = fid; rank = priority; }
        }
        if (best.isEmpty()) throw new Failure("format");
        String version = o.has("_version") && o.get("_version").isJsonObject()
                ? value(o.getAsJsonObject("_version"),"version") : "";
        return new OnlineMedia(id,label(value(o,"title"),id),
                label(value(o,"uploader"),label(value(o,"channel"),"Unknown")),best,version,(int)seconds);
    }
}
