package de.vw.mib.asl.internal.navigation.gateway;

/** P2869 compile-time subset, including the original Y5 location description calls. */
public interface INavGateway {
    int getAudioState();
    boolean isAudioStateValid();
    boolean getEtcDemoModeState();
    boolean isEtcDemoModeStateValid();
    boolean isRgActive();
    boolean isRgActiveValid();
    int getRgRouteCalculationState();
    boolean isRgRouteCalculationStateValid();
    de.vw.mib.dsi.nav.PosPosition getSoPosPosition();
    boolean isSoPosPositionValid();
    boolean isSoPosPositionDescriptionInProgressData();
    boolean isSoPosPositionDescriptionValid();
    de.vw.mib.dsi.global.NavLocation getSoPosPositionDescription();
}
