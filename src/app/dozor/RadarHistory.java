package dozor;

/** The alternate map's statistical sites use the archive's former density rule. */
final class RadarHistory {
    private final Geometry geometry=new Geometry();
    private CameraDB db;
    private boolean inside;
    private long announced=-1;

    void use(CameraDB next){
        if(db!=null)db.closeReads();
        db=next;
        inside=false;
        announced=-1;
    }
    void clear(){inside=false;}

    private boolean zone(double lat,double lon,double heading){
        final double radius=3020/Gps.METRES;
        final double longitudeScale=Gps.METRES*Math.cos(lat*Math.PI/180);
        final int course=((int)Math.round(heading)+360)%360;
        int total=0,ahead=0;
        int end=db.first((int)Math.ceil((lat+radius)*1000000)+1);
        for(int p=db.first((int)Math.floor((lat-radius)*1000000));p<end;p+=CameraDB.STEP){
            double east=(db.word(p+8)*.000001-lon)*longitudeScale;
            if(Math.abs(east)>3020)continue;
            double north=(db.word(p+4)*.000001-lat)*Gps.METRES;
            geometry.target(east,north);
            int range=geometry.metres;
            if(range>3000)continue;
            total++;
            if(range>1500)continue;
            double angle=Detector.delta(course-db.small(p+18));
            if(angle>50 && angle<130)continue;
            int along=geometry.forward(course);
            double side=Math.abs(range*Math.sin((geometry.bearing-course)*Math.PI/180));
            if(along>=-150 && side<20+.414214*Math.abs(along))ahead++;
        }
        return total>5 && (double)ahead/total+(ahead>10?.05:0)+(ahead>20?.10:0)>.6;
    }

    boolean enter(long now,double lat,double lon,double speed,double heading,boolean free){
        if(db==null || speed<3)return false;
        boolean near;
        try{near=zone(lat,lon,heading);}
        catch(CameraDB.ReadFailure damaged){
            use(null);
            if(Diagnostics.active())Resident.report("alternate_history=read_failed");
            return false;
        }finally{if(db!=null)db.closeReads();}
        boolean entered=near && !inside;
        inside=near;
        if(!entered || !free || LiveFeed.fresh(now,announced,9999))return false;
        announced=now;
        return true;
    }
}
