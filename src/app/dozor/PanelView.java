package dozor;

import de.vw.mib.view.internal.ViewHandlerServices;
import de.vw.mib.view.internal.ViewHandlerAppServices;
import de.vw.mib.viewmanager.internal.ViewHandler;

/** Contract shared with the separately loaded VW skin. */
public interface PanelView extends ViewHandler {
    void postConstructor(ViewHandlerServices services,ViewHandlerAppServices local);
    boolean attached();
    void render();
    void detach();
}
