package dozor;

import java.lang.reflect.*;
import java.util.*;
import de.vw.mib.app.AppHmiEnvironment;
import de.vw.mib.app.appadapter.AppAdapterSystemServices;
import de.vw.mib.app.framework.AppDefinition;
import de.vw.mib.cio.*;
import de.vw.mib.desktop.*;
import de.vw.mib.hmi.internal.CommonHmiServices;
import de.vw.mib.view.internal.*;
import org.dsi.ifc.displaymanagement.*;

/** Fake VW services. No SD or vehicle required. */
public class ResidentTest implements InvocationHandler {
    final Map<Integer,ContentInformationObject> items=new HashMap<>();
    final Map<Object,String> titles=new IdentityHashMap<>();
    int icons,disposed;
    volatile boolean locked,route;
    volatile int[] layout={60};
    DSIDisplayManagementListener listener;
    CioExecutor executor;
    CameraPage page;

    <T> T mock(Class<T> type){
        return type.cast(Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{type},this));
    }
    abstract class Services implements AppAdapterSystemServices, AppHmiEnvironment {
        Object appContext=this,appUIGate=this,appUIController=this,hostAppUIController=this,viewHandlerFactory=this;
        CommonHmiServices commonServices=()->Runnable::run;
        DesktopManager desktopManager=mock(DesktopManager.class);
        ViewHandlerServices viewHandlerServices=mock(ViewHandlerServices.class);
        ViewHandlerAppServices viewHandlerAppServices=()->this;
        AppDefinition appDefinition=mock(AppDefinition.class);
        Map<String,?> viewNameToScreenAreasMap=Map.of("NAV_OPTIONS_MAIN",new String[]{"screen"});
        Map<String,?> usedScreenAreas=Map.of("screen","area");
        Map<String,?> providedScreenAreaPaths=Map.of("area",new String[]{"nav","main"});
        public AppDefinition getAppInstance(){return appDefinition;}
    }
    public Object invoke(Object obj,Method m,Object[] args) {
        switch(m.getName()){
        case "isRgActiveValid":case "isRgRouteCalculationStateValid":return true;
        case "isRgActive":return route;
        case "getRgRouteCalculationState":return 0;
        case "getService":return mock(DSIDisplayManagement.class);
        case "addResponseListener":assert listener==null;listener=(DSIDisplayManagementListener)args[2];break;
        case "removeResponseListener":assert listener==args[2];listener=null;break;
        default:if(m.getReturnType().isInterface())return mock(m.getReturnType());
        }
        return null;
    }
    void press(int id){assert items.containsKey(id); executor.execute(items.get(id),null);}
}
