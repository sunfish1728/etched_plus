package com.chenjin.etchedplus;

/**
 * Pose of one jukebox. Times come from our own client tick counter plus the partial tick: the level's game time
 * starts at 0 after a dimension change and is corrected by the server every second, which would make the disc jump.
 */
public final class TurntableMotion {
    public static final float REST=-4.5f,IN=8.054f,OUT=29.96f,LIFT=.4f;
    public static long clock;
    private Turntable data;
    private float yaw=REST,lift=LIFT,drop,spin;
    private double start,stop,missing=-1;
    private float returnYaw,returnLift,returnSpin,speed;
    private float fromYaw=REST,fromLift=LIFT,fromSpin;
    private boolean insert,running,heard;

    public void accept(Turntable next,long now,boolean chunk) {
        boolean stopping=!chunk && !next.playing() && data!=null;
        data=next;
        if (stopping) {
            // A vanilla stop packet may arrive after the local coast has finished.
            if (running) end(now);
            return;
        }
        start=now-next.elapsed();
        insert=!chunk && next.elapsed()<8;
        int limit=next.length()>0?next.length():DiscMusic.SAFE_TICKS;
        running=next.playing() && (!chunk || next.elapsed()<limit);
        missing=-1;
        heard=false;
        fromYaw=yaw; // a quick swap starts from wherever the arm and platter are
        fromLift=lift;
        fromSpin=insert?spin:0;
        if (!running) {
            stop=now-20;
            returnYaw=REST;
            returnLift=LIFT;
            speed=0;
            returnSpin=next.disc().isEmpty()?0:(limit%36*10+20)%360;
        }
    }

    private static float ramp(double t) { return (float)Math.max(0,Math.min(1,t)); }
    private void end(double now) {
        running=false;
        stop=now;
        returnYaw=yaw;
        returnLift=lift;
        returnSpin=spin;
        speed=insert?ramp((now-start)/12):1;
    }

    public Turntable data() { return data; }
    public float yaw() { return yaw; }
    public float lift() { return lift; }
    public float spin() { return spin; }
    public float drop() { return drop; }

    public void heard() {
        if (!running) return;
        heard=true;
        missing=-1;
    }

    public void sample(double now,boolean active) {
        double t=Math.max(0,now-start);
        if (running) {
            if (active) heard();
            else if (missing<0) missing=now;
            int length=data.length();
            float progress=ramp(t/(length>0?length:6000.0));
            float sweep=insert?ramp((t-8)/10):1,base=insert?fromYaw+(REST-fromYaw)*ramp((t-2)/6):REST;
            drop=insert?2*(1-ramp(t/8)):0;
            yaw=base+(IN+(OUT-IN)*progress-base)*sweep;
            lift=insert?(fromLift+(LIFT-fromLift)*ramp(t/2))*(1-ramp((t-18)/5)):0;
            // Integral of a linear 12-tick acceleration, 10 degrees/tick at full speed.
            spin=(float)((fromSpin+(insert && t<12?t*t/24:t-6)*10)%360);
            // The sound counts as active while it downloads, and tracks of an album follow within a tick or two,
            // so a short silence means the end. Without any sound here only the length can tell.
            if (missing>=0 && now-missing>=10 && (heard || t>=(length>0?length:DiscMusic.SAFE_TICKS))) end(now);
        }
        if (!running) {
            double dt=now-stop;
            drop=0;
            lift=returnLift+(LIFT-returnLift)*ramp(dt/5);
            yaw=returnYaw+(REST-returnYaw)*ramp((dt-5)/10);
            float coast=ramp(dt/16);
            spin=returnSpin+speed*160*coast*(1-coast/2);
        }
    }
}
