package vwcn;

/** Back off GPS country lookups only after the factory WLAN service has
 * acknowledged the same country. Y5 discards samples more than 15 s apart. */
final class WlanCadence {
    private static volatile String confirmed;
    static volatile int allowed=-1,state=-1,result=-1;
    private WlanCadence(){}
    static void sample(String iso,int result,int allowed,int status,boolean waiting,boolean unresolved,boolean late){
        WlanCadence.allowed=allowed;state=status;WlanCadence.result=result;
        confirmed=result==0 && allowed==1 && status==1 && !waiting && !unresolved && !late ? iso : null;
    }
    static long interval(String candidate){
        String iso=confirmed;
        return iso!=null && iso.length()==3 && iso.equals(candidate)?12000L:5000L;
    }
}
