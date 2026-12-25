package dozor;

import java.lang.reflect.*;
import de.vw.mib.configuration.ConfigurationManager;
import de.vw.mib.cio.app.framework.CioIntentDefinition;

/** P2869 GridMenu reads getIcons() from the visualization, not the dynamic locator.
 * Register only Dozor/Main. Never edit the shared default long[]{0} in place. */
final class TileIcon implements InvocationHandler,CioIntentDefinition {
    // P2869's framework factory allocates the IDs before calling the executor.
    // The simple CioCreator always uses a shared NO_VISUALIZATIONS array.
    public String getAppName(){return "Dozor";}
    public String getAppInstanceName(){return "Main";}
    public String getCioName(){return "Dozor0Menu";}
    public String getIntentName(){return "Dozor0Options";}
    public String getCioIntentClassName(){return "MenuAction";}
    public String[] getCioVisualizationNames(){return new String[]{getIntentName()};}
    public int getActionId(){return 1;}
    public int getFeatureFlagId(){return -1;}
    public int getRank(){return -1;}
    public String getUsage(){return "GridMenuAction";}
    public boolean isForwardingCioIntent(){return false;}
    public String getForwardedCioIntentClassName(){return null;}
    public String getForwardedUsageName(){return null;}
    private static final String MIB="de.vw.mib.";
    private static final Class[] KEY={String.class,String.class};
    private static final Object[] NAME={"Dozor","Main"};
    private Object dispatcher,visual1,visual24,absent;
    private ConfigurationManager config;
    private Class registry;
    private long id;
    private boolean registered;
    private String stage="service";
    static TileIcon attach(Object factory) {
        TileIcon icon=new TileIcon();
        try {
            icon.install(factory);
            if(dozor.Diagnostics.active())Resident.report("icon=relay");
            return icon;
        } catch(Throwable failure) {
            icon.close();
            if(dozor.Diagnostics.active())Resident.report("icon_error="+icon.stage+" type="+failure.getClass().getName());
            return null;
        }
    }
    private static Class api(String name) throws Exception{return Class.forName(MIB+name);}
    boolean matches(Object item) throws Exception {
        long[] ids=(long[])Grid.field(item,"visualizationIds");
        return registered && id!=0 && ids!=null && ids.length==1 && ids[0]==id;
    }
    private void install(Object factory) throws Exception {
        dispatcher=Grid.field(Grid.field(factory,"scriptWidgetService"),"visualizationService");
        registry=api("appui.cio.CioVisualizationRegister");
        Class service=api("cio.framework.CioVisualizationService");
        Class impl=api("cio.CioIntentVisualizationImpl");
        absent=impl.getField("NOT_AVAILABLE").get(null);
        stage="image";
        config=(ConfigurationManager)Grid.field(factory,"configurationManager");
        visual1=image(impl,2025);
        visual24=image(impl,2026);
        if(dozor.Diagnostics.active())Resident.report("icon_skin="+config.getCurrentSkinId());
        stage="relay";
        Object relay=Proxy.newProxyInstance(service.getClassLoader(),new Class[]{service},this);
        registry.getMethod("registerRelayService",new Class[]{String.class,String.class,service})
            .invoke(dispatcher,new Object[]{"Dozor","Main",relay});
        registered=true;
        stage="lookup";
        if(id==0 || current()==absent || service.getMethod("getVisualization",new Class[]{Long.TYPE})
            .invoke(dispatcher,new Object[]{new Long(id)})!=current())throw new IllegalStateException();
    }
    // The string loader prefixes every filename with skinN/Images/. The
    // installed PNG belongs to the dynamic locator, never to the skin atlas.
    private Object image(Class impl,int number) throws Exception {
        Class scale=api("graphics.image.ScaleImage"), image=api("graphics.image.Image");
        Object source=scale.getConstructor(new Class[0]).newInstance(new Object[0]);
        scale.getMethod("setImageId",new Class[]{Integer.TYPE}).invoke(source,new Object[]{new Integer(number)});
        Object icon=image.getConstructor(new Class[]{scale}).newInstance(new Object[]{source});
        // AbstractButton.inferIndexFromState uses 6 for an enabled,
        // unpressed button and up to 17 including non-speakable states.
        // Button.updateStateImage clears the icon for out-of-range slots.
        Object icons=Array.newInstance(image,18);
        for(int i=0;i<18;i++)Array.set(icons,i,icon);
        Class colors=Array.newInstance(api("graphics.Color"),0).getClass();
        return impl.getConstructor(new Class[]{colors,icons.getClass(),colors,colors,String.class,colors,colors})
            .newInstance(new Object[]{null,icons,null,null,"Touareg+",null,null});
    }
    private Object current(){
        int skin=config.getCurrentSkinId();
        return skin==1?visual1:(skin==2 || skin==4)?visual24:absent;
    }
    void close(){
        if(!registered)return;
        try {registry.getMethod("unregisterRelayService",KEY).invoke(dispatcher,NAME);registered=false;}
        catch(Throwable ignored){if(dozor.Diagnostics.active())Resident.report("icon_release_error");}
    }
    public Object invoke(Object proxy,Method m,Object[] args) throws Throwable {
        String n=m.getName();
        if(n.equals("equals"))return proxy==args[0]?Boolean.TRUE:Boolean.FALSE;
        if(n.equals("hashCode"))return new Integer(System.identityHashCode(proxy));
        if(n.equals("toString"))return "DozorIcon";
        if(n.equals("getVisualization"))return id!=0 && ((Long)args[0]).longValue()==id?current():absent;
        if(n.equals("load")) {
            Class s=String.class;
            id=((Long)api("cio.framework.CioIdService").getMethod("getCioVisualizationId",new Class[]{s,s,s,s})
                .invoke(args[0],new Object[]{getAppName(),getAppInstanceName(),getCioName(),getIntentName()})).longValue();
        }
        return null;
    }
}
