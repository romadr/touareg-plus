package dozor;

/** Reception is independent of motion. A stationary fix still renews
 * reception. Start silently and only report outages after a valid fix. */
final class GpsVoice {
    private static final long QUIET_MS=10000;
    private static final int SEARCH=0, ONLINE=1, LOST=2;
    private int phase=SEARCH;
    private long observed=-1,validUntil,mutedUntil;

    void reset(){phase=SEARCH;observed=-1;validUntil=mutedUntil=0;}
    String update(long now,int state,boolean good,Settings settings){
        if(now<observed || now<0 || state==Gps.DEMO || !settings.enabled ||
                !settings.gpsVoice || settings.volume==0 || settings.voice<1 || settings.voice>2){
            reset();return "";
        }
        observed=now;
        if(good)validUntil=now+QUIET_MS;
        if(phase==SEARCH){
            if(good){phase=ONLINE;mutedUntil=validUntil;}
            return "";
        }
        int next=now<validUntil?ONLINE:LOST;
        if(next==phase)return "";
        phase=next;
        if(now<mutedUntil)return "";
        mutedUntil=now+QUIET_MS;
        String clip=phase==LOST?"gps_lost.mp3":"gps_found.mp3";
        return settings.voice==2?"danil_rus/"+clip:clip;
    }
}
