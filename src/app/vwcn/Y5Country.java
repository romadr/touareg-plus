package vwcn;

import de.vw.mib.asl.api.navigation.ILocationWrapper;
import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilAPI;
import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilFactory;
import de.vw.mib.asl.internal.navigation.gateway.INavGateway;
import de.vw.mib.dsi.nav.PosPosition;
import de.vw.mib.dsi.global.NavLocation;
import dozor.PositionHealth;

/** Selects the country for the factory WLAN service on the Y5 worker. */
final class Y5Country {
    private static final long FALLBACK_DELAY=15000L;
    private static final String DEFAULT_COUNTRY="RUS";
    private static long last=-1, lastWifi=-1;
    private static String candidate="",gpsCandidate="",navCandidate="",decision="";
    private static long withoutCountry=-1;
    private static String confirmedCountry="";
    private static PosPosition previous;
    private static PositionHealth prior=new PositionHealth(),sample=new PositionHealth();
    private static Y5Wifi wifi;

    static String code(String raw){
        if(raw==null)return "";
        String iso=raw.trim();
        if(iso.length()!=3)return "";
        for(int i=0;i<3;i++){
            char c=iso.charAt(i);
            if((c<'a'||c>'z') && (c<'A'||c>'Z'))return "";
        }
        iso=iso.toUpperCase(java.util.Locale.ENGLISH);
        return CountryCodes.TABLE.indexOf(" "+iso+" ")>=0?iso:"";
    }
    private static void clear(){
        candidate=navCandidate=gpsCandidate="";
        previous=null;
    }
    static String choose(int demo,String nav,boolean next,String direct,boolean fresh,int allowed){
        if(demo!=0){clear();decision="demo_or_unknown";return "";}
        if(nav.length()>0 && direct.length()>0 && !nav.equals(direct)){
            clear();decision="conflict";return "";
        }
        boolean vw=next && nav.length()>0 && nav.equals(navCandidate);
        boolean gps=fresh && direct.length()>0 && direct.equals(gpsCandidate);
        navCandidate=nav;gpsCandidate=direct;
        if(vw){decision="vw";return nav;}
        // A working radio may be relying on yesterday's country. Supply
        // today's confirmed position before that information expires.
        if(gps && (allowed==0 || allowed==1)){decision="gps";return direct;}
        decision=gps?"radio_unknown":nav.length()>0 || direct.length()>0?"confirm":"no_country";
        return "";
    }
    static String forWifi(long now,int demo,String nav,String direct,String confirmed){
        if(confirmed.length()>0)confirmedCountry=confirmed;
        if(demo==1 || nav.length()>0 || direct.length()>0 || confirmed.length()>0){
            withoutCountry=-1;
            return confirmed;
        }
        if(withoutCountry<0 || now<withoutCountry)withoutCountry=now;
        if(now-withoutCountry<FALLBACK_DELAY)return "";
        decision=confirmedCountry.length()>0?"last_country":"fallback_ru";
        return confirmedCountry.length()>0?confirmedCountry:DEFAULT_COUNTRY;
    }
    static void poll(long now){
        if(last>=0 && now>=last && now-last<WlanCadence.interval(candidate))return;
        if(now<last || now-last>15000)clear();
        last=now;
        try{
            if(wifi==null && (lastWifi<0 || now<lastWifi || now-lastWifi>=30000)){
                lastWifi=now;
                Y5Wifi w=new Y5Wifi();
                if(w.open())wifi=w;
            }
            if(wifi!=null)wifi.report(now);
        }catch(Throwable unavailable){clear();return;}

        int demo=-1,fix=-1,used=-1,rg=-1,matched=-1,calibrated=-1;
        double y=0,x=0;
        PosPosition p=null;
        String nav="",description="missing";
        try{
            ASLNavigationUtilAPI api=ASLNavigationUtilFactory.getNavigationUtilApi();
            INavGateway g=api.getNavGateway();
            if(g.isEtcDemoModeStateValid())demo=g.getEtcDemoModeState()?1:0;
            if(g.isSoPosPositionValid())p=g.getSoPosPosition();
            if(p!=null){fix=p.getState();used=p.getUsedSatellites();}
            boolean busy=g.isSoPosPositionDescriptionInProgressData();
            NavLocation loc=g.isSoPosPositionDescriptionValid()?g.getSoPosPositionDescription():null;
            description=busy?"busy":loc==null?"missing":"ready";
            if(loc!=null && !busy && demo==0 && fix==2 && used>=4){
                ILocationWrapper w=api.getLocationWrapper(loc);
                if(w!=null && w.isIsoCountryCodeAvailable())nav=code(w.getIsoCountryCode());
            }
            if(dozor.Diagnostics.active())try{
                if(g.isRgActiveValid())rg=g.isRgActive()?1:0;
            }catch(Throwable ignored){}
        }catch(Throwable missing){description="error";}
        if(p!=null && dozor.Diagnostics.active())try{
            y=p.getLatitude().getValue()/11930464.0;
            x=p.getLongitude().getValue()/11930464.0;
            matched=p.isMatchedToDigitalMap()?1:0;
            calibrated=p.isCalibrated()?1:0;
        }catch(Throwable ignored){}
        boolean changed=p!=null && p!=previous;
        String direct="";
        sample.refresh(now);
        if(demo==0 && sample.usable())direct=CountryGrid.lookup(sample.latitude(),sample.longitude());
        boolean fresh=sample.follows(prior);
        candidate=forWifi(now,demo,nav,direct,choose(demo,nav,changed,direct,fresh,WlanCadence.allowed));
        previous=p;
        if(candidate.length()>0 && wifi!=null)wifi.offer(candidate,now);
        if(dozor.Diagnostics.active())dozor.Diagnostics.event("TP25 country source="+decision+
            " demo="+demo+" vwState="+fix+" vwSat="+used+" vwNewObject="+changed+
            " desc="+description+" vwIso="+(nav.length()>0)+" matched="+matched+
            " calibrated="+calibrated+" rg="+rg+" grid="+(CountryGrid.unavailable()?"error":direct.length()>0?"interior":"unknown")+
            " gpsPair="+fresh+" service="+(wifi!=null)+sample.summary(y,x));
        PositionHealth tmp=prior;prior=sample;sample=tmp;
    }
}
