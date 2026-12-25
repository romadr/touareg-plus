package dozor;

import java.lang.reflect.*;
import java.nio.file.*;
import de.vw.mib.cio.*;
import de.vw.mib.cio.framework.*;
import de.vw.mib.appui.cio.CioVisualizationRegister;
import de.vw.mib.widgets.controller.WidgetController;
import de.vw.mib.widgets.event.OutEventListener;
import de.vw.mib.widgets.models.*;

public abstract class PanelTest extends ResidentTest {
    static class Registry implements CioVisualizationRegister,CioVisualizationService {
        CioVisualizationService relay;
        public void registerRelayService(String a,String b,CioVisualizationService service){
            assert a.equals("Dozor") && b.equals("Main") && relay==null;
            relay=service;
            relay.load((w,x,y,z)->730L);
        }
        public void unregisterRelayService(String a,String b){assert relay!=null;relay=null;}
        public CioIntentVisualization getVisualization(long id){return relay.getVisualization(id);}
        public void load(CioIdService service){}
        public void loadDone(){}
    }
    class Item implements ContentInformationObject {
        private final long[] visualizationIds={730};
        Object scriptWidgetService=this;
        final Registry visualizationService;
        Item(Registry registry){visualizationService=registry;}
        public boolean isRegistered(){return items.get(1)==this;}
        public void setAvailable(boolean available){assert available && isRegistered();}
        public void unregister(){items.remove(1);}
        public void setCustomDynamicImage(String path){assert Files.isRegularFile(Path.of(path));icons++;}
        public void setCustomTextOfVisualization(String value){titles.put(this,value);}
    }
    Item item;
    abstract void bind();
    class Button implements InvocationHandler {
        String name,text;
        boolean enabled,visible;
        int width=505,orientation=2;
        OutEventListener listener;
        WidgetController control;
        WidgetModel widget;
        Button(String name) {
            this.name=name;
            ClassLoader cl=getClass().getClassLoader();
            control=(WidgetController)Proxy.newProxyInstance(cl,new Class[]{WidgetController.class},this);
            widget=(WidgetModel)Proxy.newProxyInstance(cl,new Class[]{WidgetModel.class,AbstractTextModel.class,WidgetListModel.class},this);
        }
        public Object invoke(Object obj,Method m,Object[] a) {
            switch(m.getName()) {
            case "getController":return control;
            case "get_name":return name;
            case "get_width":return width;
            case "set_width":width=(int)a[0];break;
            case "get_orientation":return orientation;
            case "set_orientation":orientation=(int)a[0];break;
            case "set_text":text=(String)a[0];break;
            case "set_enabled":enabled=(boolean)a[0];break;
            case "set_visible":visible=(boolean)a[0];break;
            case "addOutEventListener":assert listener==null;listener=(OutEventListener)a[0];break;
            case "removeOutEventListener":assert listener==a[0];listener=null;break;
            }
            return null;
        }
        void press(){listener.outHMIEventFired("buttonReleased");}
    }
    Button title,back;
    Button[] rows=new Button[9];
    void back(){back.listener.outHMIEventFired("released");}
    void waitAudio(Resident r)throws Exception{
        for(int i=0;i<200 && r.playing();i++)Thread.sleep(25);
        assert !r.playing();
    }
}
