package dozor;

import java.lang.reflect.*;
import java.util.*;
import de.vw.mib.cio.*;
import de.vw.mib.cio.app.framework.*;
import de.vw.mib.desktop.*;
import de.vw.mib.widgets.event.ViewChangedListener;
import de.vw.mib.widgets.models.*;
import generated.de.vw.mib.gridmenu.view.internal.Gm;
import generated.de.vw.mib.nav.view.internal.Nom;

/** run-30: no Nav main assignment and no writable visualizationIds. */
public abstract class MenuTest extends PanelTest {
    final Gm gm=new Gm();
    final WidgetModel[] original={mock(WidgetModel.class),mock(WidgetModel.class)};
    WidgetModel[] children=original;
    ViewChangedListener listener;
    int registrations,skin=1;
    final Area area=new Area();
    public class Area {
        public Area getCurrentViewHandler(){return this;}
        public Gm getViewHandler(){return gm;}
        public boolean isLeft(){return false;}
        public boolean hasPopups(){return false;}
        public boolean isActive(){return true;}
    }
    class Desktop {
        final Map<String,Area> screenAreaDudes=Map.of("active screen",area);
    }
    class Manager implements DesktopManager {
        final Desktop desktopManager=new Desktop();
        public void enterView(de.vw.mib.app.framework.AppDefinition a,ViewHandlerProvider p,
            de.vw.mib.sm.MainStatemachineContext c,String name,String[] path,boolean reset,int id){
            throw new AssertionError("Unexpected desktop replacement");
        }
        public void leaveView(de.vw.mib.sm.MainStatemachineContext c,String name,String[] path,boolean reset){
            throw new AssertionError("Unexpected desktop exit");
        }
    }
    class Factory implements CioFactory,AppFrameworkCioFactory {
        final Object scriptWidgetService=this;
        final de.vw.mib.configuration.ConfigurationManager configurationManager=()->skin;
        final Registry visualizationService=new Registry();
        public CioCreator createCio(String a,String b){
            throw new AssertionError("Unexpected fallback registration");
        }
        public void createAndRegisterCio(CioIntentDefinition def,CioExecutor e) {
            assert items.isEmpty() && visualizationService.relay!=null;
            assert def.getUsage().equals("GridMenuAction") && def.getCioIntentClassName().equals("MenuAction");
            assert def.getAppName().equals("Dozor") && def.getAppInstanceName().equals("Main");
            assert def.getCioName().equals("Dozor0Menu") && def.getIntentName().equals("Dozor0Options");
            assert !def.isForwardingCioIntent() && def.getFeatureFlagId()==-1 && def.getRank()==-1;
            assert Arrays.equals(def.getCioVisualizationNames(),new String[]{"Dozor0Options"});
            executor=e;
            int action=def.getActionId();
            item=new Item(visualizationService);
            // The VW factory registers only when the callback did not veto.
            if(!e.onCioIntentRegistration(item)){items.put(action,item);registrations++;}
        }
    }
    class Nav extends Services {
        final Factory factory=new Factory();
        final Map<String,String[]> appLayer2ScreenAreaPath=Map.of();
        Nav(){
            desktopManager=new Manager();
            hostAppUIController=null;usedScreenAreas=Map.of();providedScreenAreaPaths=Map.of();
            viewNameToScreenAreasMap=Map.of("Nmcb","ScreenArea_Browser","Nposrbsa","ScreenArea_Browser");
        }
        public CioFactory getCioFactory(){return factory;}
    }
    Services menuServices(){
        gm.menu=mock(ViewModel.class);
        Nom.model=mock(ViewModel.class);
        Nom.created=()->{page=(CameraPage)Nom.current;assert children==original;};
        Nom.activated=()->{
            assert children.length==1 && children[0]==Nom.model && listener!=null;
            bind();
        };
        return new Nav();
    }
    @Override public Object invoke(Object obj,Method m,Object[] args){
        if(obj==gm.menu){
            switch(m.getName()){
            case "getChildren":return children;
            case "setChildren":
                children=(WidgetModel[])args[0];
                assert children==original || (children.length==1 && children[0]==Nom.model);
                return null;
            case "is_visible":case "areParentsVisible":case "is_activated":return true;
            case "isCovered":return false;
            case "addViewChangedListener":assert listener==null;listener=(ViewChangedListener)args[0];return null;
            case "removeViewChangedListener":assert listener==args[0];listener=null;return null;
            case "invalidate":return null;
            }
        }
        if(obj==Nom.model && m.getName().equals("is_activated"))return true;
        if(obj==Nom.model && (m.getName().equals("onEnter") || m.getName().equals("onLeave")))return null;
        return super.invoke(obj,m,args);
    }
    void restored(){assert children==original && listener==null && Nom.current==null && items.size()==1;}
}
