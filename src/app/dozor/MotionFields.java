package dozor;

import java.lang.reflect.Field;

/** The compile-time VW stub only guarantees realVehicleSpeed. Keep handles
 * to optional P2869 fields, never the packet reused by the DSI service. */
final class MotionFields {
    final Field steer,yaw,ax,ay,brake;
    private static Field lookup(Class type,String name){
        try{return type.getField(name);}catch(Exception missing){return null;}
    }
    MotionFields(Class type,boolean replay){
        steer=lookup(type,"wheelAngle");yaw=lookup(type,"yawRate");
        ax=replay?lookup(type,"longitudinalAcceleration"):null;
        ay=replay?lookup(type,"lateralAcceleration"):null;
        brake=replay?lookup(type,"brakePressure"):null;
    }
    static float read(Field field,Object sample,float limit){
        if(field!=null)try{
            float v=field.getFloat(sample);
            if(v>=-limit && v<=limit)return v;
        }catch(Exception unavailable){}
        return Float.NaN;
    }
    String line(long now,Object sample,double kmh,int lever){
        return "DZ1 replay motion t="+now+" kmh="+(float)kmh+
            " steer_deg="+read(steer,sample,1080)+" yaw_dps="+read(yaw,sample,360)+
            " ax_ms2="+read(ax,sample,100)+" ay_g="+read(ay,sample,10)+
            " brake_bar="+read(brake,sample,500)+" lever="+lever;
    }
}
