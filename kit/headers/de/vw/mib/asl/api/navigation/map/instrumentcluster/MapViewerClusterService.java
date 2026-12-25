package de.vw.mib.asl.api.navigation.map.instrumentcluster;
/** Read-only subset already used by the C11 Rebind status command. */
public interface MapViewerClusterService {
    boolean getMapViewerClusterVisibility();
    int getMapViewerClusterInstanceStatus();
}
