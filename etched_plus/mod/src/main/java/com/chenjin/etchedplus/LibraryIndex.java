package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.SongLibrary.*;
import static com.chenjin.etchedplus.client.SongLibrary.PAGE_SIZE;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

final class LibraryIndex {
    private static final Pattern CODES=Pattern.compile("§.?|[\\p{Cc}\\p{Cf}]",Pattern.DOTALL);
    private record Row(AudioStore.Entry file,String title,String artist,String text,Kind kind,int seconds) {}
    // Only the store writer invalidates. Only the library worker reads and builds rows.
    private volatile long revision;
    private long indexed=-1;
    private List<Row> rows;

    void invalidate() { revision++; }

    static String clean(String value) {
        return LibraryNet.limit(CODES.matcher(value==null?"":value).replaceAll("").strip(),256);
    }
    private static Row row(AudioStore.Entry e) {
        AudioStore.Source source=null;
        if (e.sources()!=null) for (var s:e.sources().values()) {
            if (!s.sourceId().startsWith("yt:") && !s.sourceId().startsWith("bili:")) continue;
            if (source==null || s.sourceId().compareTo(source.sourceId())<0) source=s;
        }
        Kind kind=source==null?Kind.UPLOAD:source.sourceId().startsWith("yt:")?Kind.YOUTUBE:Kind.BILIBILI;
        String title=clean(source==null?e.title():source.title());
        if (title.isEmpty()) title=clean(e.originalName());
        String artist=clean(source==null?e.artist():source.artist());
        int seconds=e.durationMs()>0?(int)Math.min(Integer.MAX_VALUE,e.durationMs()/1000)
                :source!=null && source.seconds()>0?source.seconds():-1;
        return new Row(e,title,artist,(title+"\n"+artist).toLowerCase(Locale.ROOT),kind,seconds);
    }
    LibraryNet.Reply search(AudioStore store,LibraryNet.Query q,UUID viewer,boolean shared) throws IOException {
        long version=revision;
        if (indexed!=version) {
            rebuild(store.snapshot().values());
            indexed=version;
        }
        return page(q,viewer,shared);
    }
    void rebuild(Collection<AudioStore.Entry> files) {
        rows=files.stream().filter(e->e.trashedAt()==0)
                .sorted(Comparator.comparingLong(AudioStore.Entry::lastUse).reversed().thenComparing(AudioStore.Entry::hash))
                .map(LibraryIndex::row).toList();
    }
    LibraryNet.Reply page(LibraryNet.Query q,UUID viewer,boolean shared) {
        String[] words=q.query().strip().toLowerCase(Locale.ROOT).split("(?U)\\s+");
        var matches=new ArrayList<Row>();
        outer: for (Row row:rows) {
            if (!viewer.equals(row.file.uploader()) && (q.scope()==Scope.MINE || !shared && row.kind==Kind.UPLOAD)) continue;
            for (String word:words) if (!row.text.contains(word)) continue outer;
            matches.add(row);
        }
        int total=matches.size(),pages=Math.max(1,(total+PAGE_SIZE-1)/PAGE_SIZE);
        int page=Math.max(0,Math.min(q.page(),pages-1));
        var songs=new ArrayList<Song>();
        for (int i=page*PAGE_SIZE;i<Math.min(total,(page+1)*PAGE_SIZE);i++) {
            Row r=matches.get(i);
            songs.add(new Song(PlusSource.PREFIX+r.file.name(),r.title,r.artist,r.seconds,r.kind,viewer.equals(r.file.uploader())));
        }
        return new LibraryNet.Reply(q.serial(),State.READY,page,pages,total,List.copyOf(songs));
    }
}
