package de.vw.mib.asl.api.navigation.util;

public interface ASLNavigationUtilAPI {
    de.vw.mib.classifiedvalues.ClassifiedDouble dsiToDecimal(de.vw.mib.classifiedvalues.ClassifiedInteger value);
    de.vw.mib.asl.internal.navigation.gateway.INavGateway getNavGateway();
    de.vw.mib.asl.api.navigation.ILocationWrapper getLocationWrapper(de.vw.mib.dsi.global.NavLocation location);
}
