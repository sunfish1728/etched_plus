package com.chenjin.etchedplus.client;

import com.google.gson.*;
import java.io.Reader;
import java.util.*;

public record Timeline(double duration,double diameter,Map<String,List<Key>> tracks,List<Event> events) {
    private static final int MAX_KEYS=512, MAX_EVENTS=64, MAX_ID_LENGTH=128;
    private static final double MAX_RATE=200;
    private static final float MAX_VOLUME=4f, MIN_PITCH=0.05f, MAX_PITCH=4f;
    public record Key(double time,double value,String ease) {}
    public record Event(double t,double until,String sound,String loop_sound,String particles,
                        double rate_per_s,boolean preview_audio,boolean pop,Float volume,Float pitch) {
        float gain() { return volume==null?1:volume; }
        float speed() { return pitch==null?1:pitch; }
        boolean active(double time) { return time>=t && time<until; }
    }
    public static Timeline parse(Reader reader) {
        var root=JsonParser.parseReader(reader).getAsJsonObject();
        double duration=root.get("duration").getAsDouble(), diameter=root.get("disc_diameter_px").getAsDouble();
        if (!(duration>0 && duration<=3600 && diameter>0 && diameter<=32)) throw new JsonParseException("Invalid dimensions");
        var tracks=new HashMap<String,List<Key>>();
        for (var name:List.of("disc_drop_px","disc_rpm","arm_yaw_deg","arm_lift_deg","groove_progress","glow","label_alpha")) {
            var arr=root.getAsJsonObject("tracks").getAsJsonArray(name);
            if (arr.size()>MAX_KEYS) throw new JsonParseException("Too many keys in "+name);
            var keys=new ArrayList<Key>();
            double last=-1;
            for (var element:arr) {
                var a=element.getAsJsonArray();
                var key=new Key(a.get(0).getAsDouble(),a.get(1).getAsDouble(),a.get(2).getAsString());
                if (!(key.time>=0 && key.time>last && key.time<=duration && Double.isFinite(key.value)))
                    throw new JsonParseException(name);
                ease(key.ease,0);
                last=key.time;
                keys.add(key);
            }
            if (keys.isEmpty()) throw new JsonParseException(name);
            tracks.put(name,List.copyOf(keys));
        }
        var rawEvents=root.get("events");
        if (rawEvents==null || !rawEvents.isJsonArray()) throw new JsonParseException("Invalid events");
        var eventArray=rawEvents.getAsJsonArray();
        if (eventArray.size()>MAX_EVENTS) throw new JsonParseException("Too many events");
        var gson=new Gson();
        var events=new ArrayList<Event>(eventArray.size());
        for (var element:eventArray) {
            if (!element.isJsonObject()) throw new JsonParseException("Invalid event");
            var obj=element.getAsJsonObject();
            var e=gson.fromJson(obj,Event.class);
            if (e==null || !(Double.isFinite(e.t) && e.t>=0 && e.t<=duration))
                throw new JsonParseException("Invalid event time");
            boolean ranged=e.loop_sound!=null || e.particles!=null || e.preview_audio;
            boolean hasUntil=obj.has("until") && !obj.get("until").isJsonNull();
            if (ranged && (!hasUntil || !(Double.isFinite(e.until) && e.until>e.t && e.until<=duration)))
                throw new JsonParseException("Invalid event range");
            if (hasUntil && !(Double.isFinite(e.until) && e.until>=e.t && e.until<=duration))
                throw new JsonParseException("Invalid event until");
            if (!(Double.isFinite(e.rate_per_s) && e.rate_per_s>=0 && e.rate_per_s<=MAX_RATE))
                throw new JsonParseException("Invalid event rate");
            if (e.volume!=null && !(Float.isFinite(e.volume) && e.volume>=0f && e.volume<=MAX_VOLUME))
                throw new JsonParseException("Invalid event volume");
            if (e.pitch!=null && !(Float.isFinite(e.pitch) && e.pitch>=MIN_PITCH && e.pitch<=MAX_PITCH))
                throw new JsonParseException("Invalid event pitch");
            if (e.sound!=null && e.sound.length()>MAX_ID_LENGTH
                    || e.loop_sound!=null && e.loop_sound.length()>MAX_ID_LENGTH
                    || e.particles!=null && e.particles.length()>MAX_ID_LENGTH)
                throw new JsonParseException("Invalid event id");
            events.add(e);
        }
        return new Timeline(duration,diameter,Map.copyOf(tracks),List.copyOf(events));
    }
    public static double ease(String type,double u) {
        return switch(type) {
            case "linear" -> u;
            case "in" -> u*u;
            case "out" -> u*(2-u);
            case "inout" -> u*u*(3-2*u);
            case "step" -> u<1?0:1;
            default -> throw new JsonParseException(type);
        };
    }
    public double time(double ticks,int total) { return duration*Math.max(0,Math.min(1,ticks/total)); }
    public double value(String name,double t) {
        var keys=tracks.get(name);
        var a=keys.get(0);
        if (t<=a.time) return a.value;
        for (int i=1;i<keys.size();i++) {
            var b=keys.get(i);
            if (t<b.time) return a.value+(b.value-a.value)*ease(b.ease,(t-a.time)/(b.time-a.time));
            a=b;
        }
        return a.value;
    }
    // Integrate RPM exactly so late chunk watchers see the same phase, even at different FPS.
    public double angle(double time,int ticks) {
        var keys=tracks.get("disc_rpm");
        var a=keys.get(0);
        double area=Math.min(time,a.time)*a.value;
        for (int i=1;i<keys.size() && time>a.time;i++) {
            var b=keys.get(i);
            double dt=b.time-a.time,u=Math.min(1,(time-a.time)/dt);
            double integral=switch(b.ease) {
                case "in" -> u*u*u/3;
                case "out" -> u*u*(1-u/3);
                case "inout" -> u*u*u*(1-u/2);
                case "step" -> 0;
                default -> u*u/2;
            };
            area+=dt*(a.value*u+(b.value-a.value)*integral);
            a=b;
        }
        return (area+Math.max(0,time-a.time)*a.value)*6*ticks/(20*duration);
    }
}
