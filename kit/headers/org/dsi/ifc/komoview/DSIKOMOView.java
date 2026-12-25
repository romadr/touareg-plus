package org.dsi.ifc.komoview;
public interface DSIKOMOView extends org.dsi.ifc.base.DSIBase {
    int INSTANCEID_HUD=1, ROUTEINFOELEMENTTYPE_RIE_MANEUVER=3, DISTANCEFORMAT_METER=0, DISTANCEFORMAT_KILOMETER=1;
    void setKomoViewStyle(int style);
    void setRouteInfo(RouteInfoElement[] elements);
    void setRouteInfoElement(RouteInfoElement element);
}
