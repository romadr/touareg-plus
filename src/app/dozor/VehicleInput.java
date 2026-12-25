package dozor;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;
import de.vw.mib.asl.internal.car.abstractclasses.dsiadapter.DSICarVehicleStatesAdapter;
import org.dsi.ifc.base.DSIBase;
import org.dsi.ifc.carvehiclestates.*;
import org.dsi.ifc.global.CarBCSpeed;

/** Use the real speed with its own validity and units. Ignore dashboard offsets. */
final class VehicleInput extends DSICarVehicleStatesAdapter implements LiveFeed.Input {
    private final int[] attrs={14,15};
    private DSIBase service;
    private volatile LiveFeed target;
    private final boolean radar;
    private MotionFields fields;
    VehicleInput(LiveFeed feed){this(feed,false);}
    VehicleInput(LiveFeed feed,boolean radar){target=feed;this.radar=radar;}
    void open() throws Exception {
        service=DSIProxyFactory.getDSIProxyAPI().getDSIProxy().getService(null,DSICarVehicleStates.class);
        service.setNotification(attrs,this);
    }
    public void updateDynamicVehicleInfoHighFrequent(DynamicVehicleInfoHighFrequent p,int valid){
        LiveFeed feed=target;
        if(feed==null)return;
        long now=System.currentTimeMillis();
        int state=0,unit=-1;
        float value=-1;
        try{
            CarBCSpeed speed=p==null?null:p.getRealVehicleSpeed();
            if(speed!=null && valid==1){
                state=speed.getSpeedValueState();unit=speed.getSpeedUnit();value=speed.getSpeedValue();
            }
        }catch(Throwable unavailable){}
        if(!radar){feed.vehicle(now,valid,state,unit,value);return;}
        float wheel=Float.NaN,yaw=Float.NaN;
        if(p!=null && valid==1){
            if(fields==null)fields=new MotionFields(p.getClass(),false);
            wheel=MotionFields.read(fields.steer,p,1080);
            yaw=MotionFields.read(fields.yaw,p,360);
        }
        double kmh=feed.vehicle(now,valid,state,unit,value,wheel,yaw);
        // The separate speed-only listeners for speech and parked previews
        // must never double the telemetry stream.
        if(kmh>=0 && Diagnostics.replay())Diagnostics.motion(now,p,kmh,feed.selector(now));
    }
    public void updateDynamicVehicleInfoMidFrequent(DynamicVehicleInfoMidFrequent p,int valid){
        LiveFeed feed=target;
        if(feed!=null)try{feed.selector(System.currentTimeMillis(),valid==1 && p!=null?p.getAutomaticGearShiftTransMode():0);}
        catch(Throwable unavailable){feed.selector(-1,0);}
    }
    public void asyncException(int code,String message,int request){
        LiveFeed feed=target;
        if(feed!=null){feed.selector(-1,0);feed.vehicle(-1,0,0,-1,-1);}
    }
    public void close(){
        target=null;
        if(service!=null)try{service.clearNotification(attrs,this);}catch(Throwable ignored){}
        service=null;
    }
}
