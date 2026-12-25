package dozor;

/** Displacements over two distance scales. No coordinate history and no
 * assumption that the last second's heading will persist up to the camera. */
final class RoadApproach {
    private double e,n,recentE,recentN,span;

    void reset(){e=n=recentE=recentN=span=0;}
    void move(double east,double north,double distance){
        double keep=90/(90+distance);
        e=e*keep+east;n=n*keep+north;
        keep=25/(25+distance);
        recentE=recentE*keep+east;recentN=recentN*keep+north;
        span=Math.sqrt(e*e+n*n);
    }

    /** Reject a persistently separate road, not an instantaneous error in
     * the camera bearing. Offset has a sign in the camera's local frame. */
    boolean separate(Geometry g,double east,double north,boolean junction){
        double trace=g.lateral(e,n);
        double drift=g.lateral(recentE,recentN);
        double miss=east*recentN-north*recentE;
        double short2=recentE*recentE+recentN*recentN;
        boolean returning=short2>100 && miss*miss<=100*short2;
        // Driver has already left the approach to a controlled junction.
        if(junction && g.side>=9 && g.offset*trace<0 && Math.abs(trace)>4 && !returning)return true;
        if(g.side<14)return false;
        if(span<12)return g.side>17;
        // Both displacement estimates must support the same parallel offset.
        // A sustained change in either lateral component suggests a bend.
        if(Math.abs(trace)>2.5+.035*span || Math.abs(drift)>4)return false;
        if(Math.abs(g.offset+trace)<=17)return false;
        double far=east*n-north*e;
        return !returning || Math.abs(far)>10*span;
    }

    boolean needsBaseline(Geometry g){return span<40 && g.side>=16;}

    /** Seconds of support needed for a new target. Short approaches can
     * qualify on one verified fix. Very distant targets have a time cap. */
    static double required(int metres,double mps,boolean bump){
        double eta=Math.max(0,metres)/mps;
        return Math.min(5.5,.15+eta*(bump?.04:.085));
    }
}
