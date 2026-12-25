package dozor;

import java.io.File;

/** Optional C11 telemetry. Forward events only during an active removable-media session.
 * Never emit coordinates, a point ID, an external error message or a raw dash row. */
class TripLog {
    interface Sink { void line(String text); }
    private static final class C11 implements Sink {
        public void line(String text) { if(dozor.Diagnostics.active())vwcn.Log.log(text); }
    }
    private final Sink sink;

    private boolean unavailable;
    private volatile boolean active;
    TripLog() { this(null); }
    TripLog(File marker) { this(marker,new C11()); }
    TripLog(File marker,Sink logger) { sink=logger; }
    boolean started(){return active;}
    boolean enabled() { return active && Diagnostics.active(); }
    private void disable() {active=false;}
    boolean check(long ms) {
        if(!Diagnostics.active() || unavailable){disable();return false;}
        active=true;return true;
    }
    // Diagnostics owns the only queue. A second one would lose audio on OFF.
    void audio(long at,String event) {
        if(enabled())write("DZ1 audio t="+at+" "+event);
    }
    final void write(String line) {
        if (!active) return;
        try { sink.line(line); }
        catch (LinkageError missing) { unavailable=true;disable(); }
        catch (RuntimeException failure) { disable(); }
    }
    void close() {disable();}
}
