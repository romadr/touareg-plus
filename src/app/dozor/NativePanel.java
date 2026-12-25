package dozor;

import java.lang.reflect.Constructor;
import java.util.Iterator;
import java.util.Map;
import de.vw.mib.view.internal.ViewHandlerServices;
import de.vw.mib.view.internal.ViewHandlerAppServices;
import de.vw.mib.viewmanager.internal.ViewHandler;
import de.vw.mib.widgets.View;
import de.vw.mib.widgets.event.ViewChangedListener;
import de.vw.mib.widgets.models.ViewModel;
import de.vw.mib.widgets.models.WidgetModel;

/** The navigation adapter supplies the template services. Only a live GridMenu
 * can host the controls. Never request a navigation layer or replace the
 * desktop's active view, provider, or state machine. All calls run on HMI. */
final class NativePanel implements Grid.Panel,ViewChangedListener {
    private static final String MENU="generated.de.vw.mib.gridmenu.view.internal.Gm";
    private final Resident owner;
    private final Object ctrl,gate;
    private PanelView page;
    private ViewModel host;
    private WidgetModel[] saved,content;
    private int phase;
    private boolean closing;
    private String stage;

    NativePanel(Resident session,Object ctx,Object gate) throws Exception {
        owner=session;
        ctrl=Grid.field(ctx,"appUIController");
        this.gate=gate;
    }
    private static Object call(Object target,String method) throws Exception {
        return target.getClass().getMethod(method,new Class[0]).invoke(target,new Object[0]);
    }
    private static boolean visible(ViewModel view){
        return view!=null && view.is_activated() && view.is_visible() &&
            view.areParentsVisible() && !view.isCovered();
    }
    private ViewModel findMenu() throws Exception {
        stage="desktop";
        Object desktop=Grid.field(ctrl,"desktopManager");
        Map areas;
        try {areas=(Map)Grid.field(desktop,"screenAreaDudes");}
        catch(NoSuchFieldException proxy){
            areas=(Map)Grid.field(Grid.field(desktop,"desktopManager"),"screenAreaDudes");
        }
        stage="grid";
        ViewModel result=null;
        for(Iterator it=areas.values().iterator();it.hasNext();) {
            Object area=it.next();
            if(area==null)continue;
            Object active=call(area,"getCurrentViewHandler");
            if(active==null)continue;
            Object handler=call(active,"getViewHandler");
            if(handler==null || !MENU.equals(handler.getClass().getName()))continue;
            stage="visibility";
            if(!Boolean.TRUE.equals(call(active,"isActive")) ||
               !Boolean.FALSE.equals(call(area,"isLeft")) ||
               !Boolean.FALSE.equals(call(area,"hasPopups")))continue;
            ViewModel view=((ViewHandler)handler).getView();
            if(!visible(view))continue;
            if(result!=null && result!=view)throw new IllegalStateException("ambiguous");
            result=view;
        }
        if(result==null)throw new IllegalStateException("inactive GridMenu");
        return result;
    }
    private boolean ownsContent() {
        if(host==null || content==null)return false;
        WidgetModel[] now=host.getChildren();
        return now!=null && now.length==1 && now[0]==content[0];
    }
    public void open() throws Exception {
        if(page!=null){close();return;}
        boolean ok=false;
        try {
            host=findMenu();
            stage="services";
            Object factory=Grid.field(gate,"viewHandlerFactory");
            ViewHandlerServices services=(ViewHandlerServices)Grid.field(factory,"viewHandlerServices");
            ViewHandlerAppServices local=(ViewHandlerAppServices)Grid.field(factory,"viewHandlerAppServices");
            stage="template";
            Constructor ctor=PageFactory.resolve(factory);
            stage="construct";
            page=(PanelView)ctor.newInstance(new Object[]{owner,new Runnable(){public void run(){close();}}});
            page.postConstructor(services,local);
            stage="create";
            page.create();phase=1;
            stage="setup";
            page.setup();phase=2;
            ViewModel child=page.getView();
            if(child==null || child==host)throw new IllegalStateException("layout");
            stage="mount";
            saved=host.getChildren();
            if(saved==null || saved.length==0 || !visible(host))throw new IllegalStateException("host");
            host.addViewChangedListener(this);
            content=new WidgetModel[]{child};
            host.setChildren(content);
            if(!ownsContent())throw new IllegalStateException("mount");
            stage="init";
            page.init(true);phase=3;
            child.onEnter();phase=4;
            stage="activate";
            page.activate();phase=5;
            stage="controls";
            if(!child.is_activated() || !page.attached())throw new IllegalStateException("controls");
            page.render();
            host.invalidate();
            ok=true;
            if(dozor.Diagnostics.active())Resident.report("page=attached host=GridMenu");
        } finally {
            if(!ok) {
                if(dozor.Diagnostics.active())Resident.report("page_failed="+stage);
                close();
            }
        }
    }
    private void cleanupError(String op){if(dozor.Diagnostics.active())Resident.report("page_cleanup="+op);}
    public void close(){
        if(closing || (page==null && host==null))return;
        closing=true;
        try {
            if(host!=null && saved!=null)try{host.removeViewChangedListener(this);}catch(Throwable e){cleanupError("listener");}
            if(phase>=5)try{page.deactivate();}catch(Throwable e){cleanupError("deactivate");}
            if(page!=null)try{page.detach();}catch(Throwable e){cleanupError("detach");}
            if(phase>=4)try{page.getView().onLeave();}catch(Throwable e){cleanupError("leave");}
            if(phase>=3)try{page.deinit();}catch(Throwable e){cleanupError("deinit");}
            try {
                // A screen change may already have replaced the subtree.
                if(ownsContent()){host.setChildren(saved);host.invalidate();}
            } catch(Throwable e){cleanupError("restore");}
            if(phase>=2)try{page.teardown();}catch(Throwable e){cleanupError("teardown");}
            if(phase>=1)try{page.destroy();}catch(Throwable e){cleanupError("destroy");}
            if(phase>0)if(dozor.Diagnostics.active())Resident.report("page=closed");
        } finally {
            host=null;page=null;content=saved=null;phase=0;closing=false;
        }
    }
    public void tick(){
        if(page==null || closing)return;
        if(!visible(host) || !ownsContent() || !page.attached()){close();return;}
        page.render();
    }
    public void viewLeaving(View view){close();}
    public void viewLeft(View view){close();}
    public void viewCovered(){close();}
    public void viewUncovered(){}
    public void viewInited(View view){}
    public void viewEntered(View view){}
    public void viewChanged(View view){}
}
