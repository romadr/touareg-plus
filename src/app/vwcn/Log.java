package vwcn;

/** Preserve C11 linkage without producing a permanent log in RAM. */
public final class Log {
    private Log(){}
    public static void log(String text){
        if(!dozor.Diagnostics.active() || text==null)return;
        // The adapter's original line includes the country. Log only
        // the request phase, separately from selection and radio status.
        if(text.startsWith("Y5 W2 SEND "))text="TP25 wlan request=attempt";
        else if(text.startsWith("Y5 W2 RESPONSE "))text="TP25 wlan request=response";
        else if(text.startsWith("Y5 W2 TIMEOUT "))text="TP25 wlan request=timeout";
        else if(text.startsWith("Y5 W2 LATE "))text="TP25 wlan request=late";
        dozor.Diagnostics.event(text);
    }
}
