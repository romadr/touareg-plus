package vwcn;

/** Preserve the original dashboard startup and give the resident one early
 * chance. Y5.pulse remains the independent late entry point. */
public final class EarlyDash {
    private EarlyDash(){}
    public static void start() {
        try { Dash.start(); }
        finally {
            try {dozor.Resident.pulse();}catch(Throwable unavailable){}
        }
    }
    public static boolean stopped(){return Dash.stop;}
}
