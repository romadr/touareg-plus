package dozor;

/** Local east/north frame in metres, shared by the vehicle, camera and arc.
 * The database search is bounded to 2.1 km. Only round for display and
 * for the discrete crossing convention used by the tracking state machine. */
final class Geometry {
    private static final double RAD=Math.PI/180;
    private double east,north,rightE,rightN;
    double distance,side,width,offset;
    int metres,bearing;

    static int azimuth(double east,double north){
        return ((int)Math.round(Math.atan2(east,north)/RAD)+360)%360;
    }
    void target(double e,double n){
        east=e;north=n;
        distance=Math.sqrt(e*e+n*n);
        metres=(int)Math.round(distance);
        side=Double.MAX_VALUE;width=offset=0;
        bearing=azimuth(e,n);
    }
    int forward(int course){
        double radians=course*RAD;
        return (int)Math.round(east*Math.sin(radians)+north*Math.cos(radians));
    }
    double lateral(double e,double n){return e*rightE+n*rightN;}

    /** Project onto the road and its normal. Combine the local positioning
     * allowance and the angular spread of this record in quadrature. */
    boolean covers(int mode,int direction,int angle,int front,int rear,int fixed,int advance){
        if(mode==0){
            double radius=fixed>0?fixed*1.1:(front-advance)*1.1+advance;
            return distance<radius;
        }
        double radians=direction*RAD;
        rightE=Math.cos(radians);rightN=-Math.sin(radians);
        offset=lateral(east,north);
        double axis=north*rightE-east*rightN;
        int range=front;
        if(mode==2 && axis<0){axis=-axis;range=rear;}
        if(fixed>0)range=fixed;
        // Outside longitudinal coverage there is no lateral edge to coast over.
        double reach=mode>=3 && axis<0?rear:range;
        if(axis<=(mode>=3?-rear:-5) || axis>=range || distance>reach*(fixed>0?1:1.1))return false;
        side=Math.abs(offset);
        double spread=Math.abs(axis)*Math.tan(angle*RAD*.5);
        width=Math.sqrt(100+spread*spread)+Math.min(2,spread*.1);
        return side<=width;
    }
}
