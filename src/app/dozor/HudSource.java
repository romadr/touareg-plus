package dozor;

import de.vw.mib.genericevents.EventDispatcherHSM;

/** Inspect an existing MOST HUD adapter without creating services or issuing
 * any display requests. A missing adapter or an idle state proves nothing. */
public final class HudSource {
    private static final String STREAM="de.vw.mib.asl.internal.mapstream.";
    private static final String DM=STREAM+"common.api.displaymanagement.";
    private HudSource(){}
    public static boolean map(){
        String step="controller";
        try {
            Object target=EventDispatcherHSM.class.getMethod("getTarget",new Class[]{Integer.TYPE})
                .invoke(NavAudio.events().getEventDispatcher(),new Object[]{new Integer(1490006)});
            if(target==null || !target.getClass().getName().equals(STREAM+"mosthud.controller.MostHudController"))
                throw new IllegalStateException();
            step="services";
            Object manager=Grid.field(target,"_categoryManager");
            Object services=Grid.field(manager,"_registeredServices");
            Class key=Class.forName(DM+"asl.DisplayManagementService2");
            Object adapter=services.getClass().getMethod("get",new Class[]{Object.class})
                .invoke(services,new Object[]{key});
            step="adapter";
            if(adapter==null || !adapter.getClass().getName().equals(DM+"DisplayManagementAdapter2"))
                throw new IllegalStateException();
            int display=((Integer)Grid.field(adapter,"_displayId")).intValue();
            int context=((Integer)Grid.field(adapter,"activeContext")).intValue();
            if(dozor.Diagnostics.active())Resident.report("hud=most display="+display+" context="+context);
            // P2869 sets context 4 only after a successful switch to {60}.
            return display==5 && context==4;
        } catch(Throwable unavailable) {
            if(dozor.Diagnostics.active())Resident.report("hud=most_missing step="+step+" type="+unavailable.getClass().getName());
            return false;
        }
    }
}
