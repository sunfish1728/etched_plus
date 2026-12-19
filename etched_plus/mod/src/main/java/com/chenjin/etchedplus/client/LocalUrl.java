package com.chenjin.etchedplus.client;

import java.io.*;
import java.net.*;
import java.nio.file.*;

/** Etched 3.0.4 casts URL.openConnection() to HttpURLConnection, even for local audio. */
final class LocalUrl {
    static URL of(Path file) throws IOException {
        long size = Files.size(file);
        return new URL(null, file.toUri().toASCIIString(), new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) {
                return new HttpURLConnection(url) {
                    @Override public void connect() { connected = true; }
                    @Override public void disconnect() { connected = false; }
                    @Override public boolean usingProxy() { return false; }
                    @Override public int getResponseCode() { return HTTP_OK; }
                    @Override public long getContentLengthLong() { return size; }
                    @Override public String getHeaderField(String name) {
                        return "Cache-Control".equalsIgnoreCase(name) ? "max-age=3600" : null;
                    }
                    @Override public InputStream getInputStream() throws IOException {
                        return Files.newInputStream(file);
                    }
                };
            }
        });
    }
}
