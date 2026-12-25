package dozor;

/** Per-detector cache. Keep row offsets in the same order as the latitude scan.
 * The padded rectangle contains every 2100 m search while the car is inside
 * the smaller rectangle. No cache is shared by two database generations. */
final class Nearby {
    private static final double RAD=Math.PI/180, METRES=6372795.0*RAD;
    private static final double PAD=500;
    static final double REACH=Detector.MAX_DISTANCE+5;
    private static final double LAT_PAD=PAD/METRES;
    private final CameraDB db;
    private double y=999,x,lonPad;
    private int[] rows=new int[64];
    private int size,setting;
    int hits,refills;
    Nearby(CameraDB db) { this.db=db; }
    int at(int index) { return rows[index]; }
    int select(double lat,double lon) {
        return select(lat,lon,-1);
    }
    int select(double lat,double lon,int distance) {
        if (setting==distance && Math.abs(lat-y)<=LAT_PAD && Math.abs(lon-x)<=lonPad){hits++;return size;}
        refills++;
        setting=distance;
        y=lat; x=lon;
        // Use the smallest east-west scale over all latitudes at which the cache is valid.
        double pole=Math.min(90,Math.abs(lat)+LAT_PAD);
        double scale=METRES*Math.cos(pole*RAD);
        lonPad=PAD/scale;
        double reach=distance>100?1.1*distance+5:REACH;
        double maxLon=(reach+PAD)/scale;
        double maxLat=(reach+PAD)/METRES;
        int from=db.first((int)Math.floor((lat-maxLat)*1e6));
        int end=db.first((int)Math.ceil((lat+maxLat)*1e6)+1);
        size=0;
        for (int p=from;p<end;p+=CameraDB.STEP) {
            double dx=Math.abs(db.word(p+8)*.000001-lon);
            if (dx>maxLon) continue;
            // Reject once per cache refill instead of fetching both coordinates
            // and the ranges again on each fix. Fixed ranges already use
            // the tighter rectangle above.
            if(distance>=0 && distance<=100){
                int range=Math.max(db.small(p+20),db.small(p+22))+distance;
                double bound=PAD+1.1*range+5;
                if(dx*scale>bound || Math.abs(db.word(p+4)*.000001-lat)*METRES>bound)continue;
            }
            if (size==rows.length) {
                int[] larger=new int[size*2];
                System.arraycopy(rows,0,larger,0,size);
                rows=larger;
            }
            rows[size++]=p;
        }
        return size;
    }
}
