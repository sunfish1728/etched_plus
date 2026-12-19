package com.chenjin.etchedplus;

import java.util.*;

public enum VinylPattern {
    MARBLE(0, "/wAAAAAAAAD//wAAAAAAAAAAAAAA//8AAAAAAAD//wAAAAD/AAAAAAD/////AAD//wAAAAAA////AAAA/////wAAAAD///8AAAAAAAD//wAAAAAA////AAAAAAAAAAAAAP///////wAAAAD/"),
    SPLATTER(0, "AAAAAAAA/wAAAP8AAAAAAAAAAAAAAAAAAAAAAAAAAP//AAAAAAAA/wAAAAAA/wAAAAAAAAD/AAAAAAAAAAAAAAAAAP//AAAAAAAA//8AAAAAAAAAAAAAAAAAAP8AAAAAAAAAAAAAAAAAAAAA"),
    SWIRL(0, "AAAAAAAAAAAAAAAAAAAA/wD///////8AAAAAAP8A//8AAAAAAAAA/////wAAAAAAAAD///8AAAAAAAAAAAD/////AAAAAP8AAAAAAP//AP8AAAAA/////////wD/AAAAAAAA//8AAAAAAAAA"),
    SPLIT(2, "//8AAAD//////wAAAAAAAP///////wAAAAAAAAD///////8AAAAAAAD//////wAAAAAAAP///////wAAAAAAAP////////8AAAAAAAAAAP///////wAAAAAAAAD//////wAAAAAAAP//AAAA"),
    RINGS(3, "//8A////AAAAAAAAAAAA//8AAAD//////wAAAP//AAD///////8AAP//AAD//wD//wAA//8AAP//AAD//wAA//8AAP///wAAAP///wAA//8AAAD//////wAAAP//AAAAAAAAAAAA////AP//"),
    SUNBURST(4, "//////8AAAD//////wAAAAAAAAAA////AAAAAAD//wAAAAAAAAAA/////////wD/////////////////////////AAAAAAD/AAAAAAD//wAAAAAA////AAAAAAAAAAD//////wAAAP//////"),
    GRADIENT(4, "QICAgL9AQEBAgICAv7+/vwBAQEBAgICAv7+/v/8AAEBAQEC/v7+///8AAEBAQAC/v7///wAAQEBAQL+/v7///wAAQEBAQICAgL+/v7///wBAQEBAgICAv7+/v/9AQEBAgICAv7+/v0CAgIC/"),
    STARS(5, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/wAAAAAAAAD/AAAAAAAAAAAAAP///wAAAAD/AAAAAP8AAAAA/wAAAAAAAAAAAAAAAAD///8AAAAAAAD/AAAAAAD/AAAAAAAAAAAAAAAAAAAAAAAA");

    public final int level;
    // Row-major mask alpha over the 108 shared disc pixels. Retain overlap for successive layers.
    private final byte[] alpha;
    VinylPattern(int level,String mask) {
        this.level=level;
        alpha=Base64.getDecoder().decode(mask);
    }
    double coverage(int pixel) { return Byte.toUnsignedInt(alpha[pixel])/255.0; }
    public String id() { return name().toLowerCase(Locale.ROOT); }
    public String key() { return "pattern.etched_plus."+id(); }
    public String template() { return id()+"_press_template"; }
}
