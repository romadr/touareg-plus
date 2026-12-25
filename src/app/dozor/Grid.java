package dozor;

import java.io.*;
import java.lang.reflect.Field;
import de.vw.mib.appadapter.nav.NavAdapter;
import de.vw.mib.app.appadapter.AppAdapterSystemServices;
import de.vw.mib.cio.*;
import de.vw.mib.cio.app.framework.AppFrameworkCioFactory;
import de.vw.mib.threads.MIBInvoker;

/** A single entry point. No extra GridMenu entries on any failure path. */
final class Grid implements CioExecutor {
    private final Resident owner;
    private final AppAdapterSystemServices services;
    private ContentInformationObject tile,candidate;
    private boolean registering,retryLabel;
    private MIBInvoker ui;
    private Object gate,context;
    private Panel panel;
    private TileIcon icon;
    private volatile boolean closed,pending;
    private volatile long retryAt;
    interface Panel { void open() throws Exception;void close();void tick(); }
    private Grid(Resident session,AppAdapterSystemServices s){owner=session;services=s;}
    static Field member(Object obj,String name) throws Exception {
        for(Class cls=obj.getClass();cls!=null;cls=cls.getSuperclass()) {
            try {
                Field f=cls.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch(NoSuchFieldException next){}
        }
        throw new NoSuchFieldException(name);
    }
    static Object field(Object obj,String name) throws Exception {return member(obj,name).get(obj);}
    static Grid attach(Resident owner) {
        AppAdapterSystemServices s=NavAdapter.getSystemServices();
        if(s==null || s.getCioFactory()==null)return null;
        Grid grid=new Grid(owner,s);
        grid.findUi();
        return grid.ui==null ? null : grid;
    }
    private void findUi() {
        try {
            context=field(services,"appContext");
            gate=field(context,"appUIGate");
            Object common=field(gate,"commonServices");
            Class api=Class.forName("de.vw.mib.hmi.internal.CommonHmiServices");
            ui=(MIBInvoker)api.getMethod("getHmiThreadInvoker",new Class[0]).invoke(common,new Object[0]);
        } catch(Throwable t) {if(dozor.Diagnostics.active())Resident.report("menu_context="+t.getClass().getName());}
    }
    // Same stock pictogram in the dynamic slot and in the three skin atlases.
    private String iconPath() throws IOException {
        File path=new File("/tmp/touareg-plus.png");
        InputStream in=Grid.class.getResourceAsStream("/dozor/touareg-plus.png");
        if(in==null)throw new IOException("tile");
        try{
            FileOutputStream out=new FileOutputStream(path);
            try {
                byte[] buf=new byte[1024];
                int n;
                while((n=in.read(buf))>0)out.write(buf,0,n);
            } finally {out.close();}
        } finally {in.close();}
        return path.getAbsolutePath();
    }
    private void paint() throws Throwable {
        if(closed)return;
        if(panel!=null)try {panel.tick();}
        catch(Throwable failure) {
            try {panel.close();}catch(Throwable ignored){}
            panel=null;
            if(dozor.Diagnostics.active())Resident.report("page_inactive="+failure.getClass().getName());
        }
        if(tile!=null)return;
        CioFactory factory=services.getCioFactory();
        try {
            if(factory instanceof AppFrameworkCioFactory)icon=TileIcon.attach(factory);
            if(icon!=null) {
                registering=true;
                try {((AppFrameworkCioFactory)factory).createAndRegisterCio(icon,this);}
                catch(Throwable failure) {
                    // Once the factory has accepted a tile, don't create a duplicate.
                    if(candidate!=null)throw failure;
                    if(dozor.Diagnostics.active())Resident.report("icon_factory="+failure.getClass().getName());
                } finally {registering=false;}
            }
            if(candidate==null){
                if(icon!=null){icon.close();icon=null;}
                if(dozor.Diagnostics.active())Resident.report("icon=dynamic_only");
                candidate=factory.createCio("Dozor","Main").setCioName("Dozor0Menu")
                    .setCioIntentName("Dozor0Options").setActionId(1).register("MenuAction","GridMenuAction",this);
            } else {
                if(!candidate.isRegistered())throw new IllegalStateException("tile declined");
                if(dozor.Diagnostics.active())Resident.report("icon=registered");
            }
            if(candidate==null)throw new IllegalStateException("no tile");
            try {candidate.setCustomDynamicImage(iconPath());}catch(Throwable e){if(dozor.Diagnostics.active())Resident.report("icon_dynamic_unsupported");}
            candidate.setCustomTextOfVisualization("Touareg+");
            candidate.setAvailable(true);
            tile=candidate;
            if(dozor.Diagnostics.active())Resident.report("grid_registered=0");
        } finally {
            try {if(tile==null && candidate!=null)candidate.unregister();}
            finally {
                candidate=null;
                if(tile==null && icon!=null){icon.close();icon=null;}
            }
        }
    }
    private void dispatch(Runnable job) {
        if(ui==null)job.run();else ui.invoke(job);
    }
    void refresh() {
        if(closed || pending)return;
        long now=System.currentTimeMillis();
        if(now<retryAt && retryAt-now<=30000)return;
        pending=true;
        try {dispatch(new Runnable(){public void run(){
            try {paint();retryAt=0;}
            catch(Throwable t){
                retryAt=System.currentTimeMillis()+30000;
                if(dozor.Diagnostics.active())Resident.report("grid_error="+t.getClass().getName());
            }
            finally {pending=false;}
        }});} catch(Throwable t){retryAt=now+30000;pending=false;if(dozor.Diagnostics.active())Resident.report("invoker_error");}
    }
    void close() {
        closed=true;
        dispatch(new Runnable(){public void run(){
            try {if(panel!=null)panel.close();}
            finally {try{if(tile!=null)tile.unregister();}finally{if(icon!=null)icon.close();tile=null;}}
        }});
    }
    public boolean onCioIntentRegistration(ContentInformationObject obj){
        // P2869 Factory.registerIfRequested registers on false. True vetoes it.
        if(!registering || closed || candidate!=null || tile!=null || obj==null)return true;
        try {
            if(icon.matches(obj)){candidate=obj;return false;}
            if(dozor.Diagnostics.active())Resident.report("icon=id_mismatch");
        } catch(Throwable e){if(dozor.Diagnostics.active())Resident.report("icon_check="+e.getClass().getName());}
        return true;
    }
    public void execute(final ContentInformationObject obj,CioActionParameters params) {
        if(obj==null || closed || obj!=tile)return;
        if(ui==null)findUi();
        if(ui==null){if(dozor.Diagnostics.active())Resident.report("page=no_invoker");return;}
        try {dispatch(new Runnable(){public void run(){
            if(closed || tile!=obj)return;
            try {
                if(dozor.Diagnostics.active())Resident.report("menu_pressed=0");
                if(panel==null)panel=new NativePanel(owner,context,gate);
                if(retryLabel)try{tile.setCustomTextOfVisualization("Touareg+");retryLabel=false;}catch(Throwable ignored){}
                panel.open();
            } catch(Throwable t){
                if(panel!=null)try{panel.close();}catch(Throwable ignored){}
                panel=null;
                if(dozor.Diagnostics.active())Resident.report("page_unavailable="+t.getClass().getName());
                try {tile.setCustomTextOfVisualization("Touareg+ · повторить");retryLabel=true;}catch(Throwable ignored){}
            }
        }});}catch(Throwable t){if(dozor.Diagnostics.active())Resident.report("dispatch_error");}
    }
}
