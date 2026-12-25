package org.dsi.ifc.displaymanagement;
import org.dsi.ifc.global.ResourceLocator;
public interface DSIDisplayManagement extends org.dsi.ifc.base.DSIBase {
    void createImageDisplayable(ResourceLocator path,int id);
    void requestUpdateImageDisplayable(ResourceLocator path,int id);
    void destroyImageDisplayable(int id);
    void showDisplayables(int display,int[] layout,int session);
    void getAvailableDisplays();
    void getDisplaySize(int id);
    void getExtents(int id);
    void setUpdateRate(int id,int rate);
    void getUpdateRate(int id);
    void getDisplayType(int id);
}
