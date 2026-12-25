package dozor;

import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilAPI;
import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilFactory;
import de.vw.mib.asl.internal.navigation.gateway.INavGateway;
import de.vw.mib.dsi.nav.PosPosition;

/** Read the current fields every poll, even when VW reuses the position object. */
final class PositionSample {
    double y,x,hdop;
    int state=Gps.UNAVAILABLE,used;
    PosPosition fix;
    void read() {
        y=x=hdop=0;
        used=0;
        state=Gps.UNAVAILABLE;
        fix=null;
        try {
            ASLNavigationUtilAPI api=ASLNavigationUtilFactory.getNavigationUtilApi();
            INavGateway gateway=api.getNavGateway();
            if (gateway.isEtcDemoModeStateValid()) {
                if (gateway.getEtcDemoModeState()) state=Gps.DEMO;
                else if (gateway.isSoPosPositionValid()) {
                    fix=gateway.getSoPosPosition();
                    if (fix!=null) {
                        state=fix.getState();
                        if (state==Gps.THREE_D) {
                            used=fix.getUsedSatellites();
                            hdop=fix.getHdop();
                            y=api.dsiToDecimal(fix.getLatitude()).getValue();
                            x=api.dsiToDecimal(fix.getLongitude()).getValue();
                        }
                    }
                }
            }
        } catch (RuntimeException unavailable) { state=Gps.UNAVAILABLE; }
    }
}
