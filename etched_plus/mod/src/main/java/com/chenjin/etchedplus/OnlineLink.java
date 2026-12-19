package com.chenjin.etchedplus;

import java.util.Locale;
import java.util.regex.Pattern;

record OnlineLink(String id, String url, boolean youtube) {
    private static final Pattern LINK = Pattern.compile(
            "(?i:https?://((?:(?:www|music|m)\\.)?youtube\\.com|youtu\\.be|(?:(?:m|www)\\.)?bilibili\\.com|b23\\.tv))"
            + "/([A-Za-z0-9_/-]+)(?:\\?([A-Za-z0-9._~%=&+/-]*))?(?:#[A-Za-z0-9._~%=&+/-]*)?");
    private static final Pattern VIDEO = Pattern.compile("video/(BV[A-Za-z0-9]{10}|av[1-9][0-9]{0,18})/?");
    private static final Pattern CLIP = Pattern.compile("(?:shorts|live)/([A-Za-z0-9_-]{11})/?");

    static OnlineLink parse(String raw) {
        if (raw == null || raw.length() > 4096) return null;
        var m = LINK.matcher(raw);
        if (!m.matches()) return null;
        String host = m.group(1).toLowerCase(Locale.ROOT), path = m.group(2);
        String v = null, part = null, list = null;
        if (m.group(3) != null) for (String pair : m.group(3).split("&")) {
            String[] kv = pair.split("=",2);
            if (kv.length != 2) continue;
            switch (kv[0]) {
                case "v" -> { if (v != null) return null; v = kv[1]; }
                case "p" -> { if (part != null) return null; part = kv[1]; }
                case "list" -> list = kv[1];
            }
        }
        if (host.equals("b23.tv")) return path.matches("[A-Za-z0-9_-]{1,64}")
                ? new OnlineLink("b23:"+path,"https://b23.tv/"+path,false) : null;
        if (host.endsWith("bilibili.com")) {
            var video = VIDEO.matcher(path);
            if (!video.matches()) return null;
            if (part == null) part = "1";
            if (!part.matches("[1-9][0-9]{0,5}")) return null;
            String key = video.group(1)+"?p="+part;
            return new OnlineLink("bili:"+key,"https://www.bilibili.com/video/"+key,false);
        }
        if (host.equals("youtu.be")) v = path;
        else if (path.equals("playlist") || (path.equals("watch") && v == null))
            return list != null && list.matches("[A-Za-z0-9_-]+") ? new OnlineLink("playlist","",true) : null;
        else if (!path.equals("watch")) {
            var clip = CLIP.matcher(path);
            if (!clip.matches()) return null;
            v = clip.group(1);
        }
        return v != null && v.matches("[A-Za-z0-9_-]{11}")
                ? new OnlineLink("yt:"+v,"https://www.youtube.com/watch?v="+v,true) : null;
    }
}
