package dozor;

/** Short-horizon prediction only. The wheel sensor and yaw rate on P2869
 * are positive to the left, while navigation headings increase clockwise. */
final class Trajectory {
    private long at=-1;
    private double wheel,yaw,turn;
    private boolean ready;

    void reset(){at=-1;ready=false;}
    void sample(long ms,double kmh,double steer,double rate){
        if(ms<0 || !(kmh>=2 && kmh<=300 && Math.abs(steer)<=1080 && Math.abs(rate)<=360)){
            reset();return;
        }
        long dt=ms-at;
        if(at>=0 && dt>=0 && dt<200)return;
        ready=at>=0 && dt>=200 && dt<=400 && kmh>=5 && kmh<=50;
        if(ready){
            double rotation=(steer-wheel)*1000/dt;
            // One-second change in degrees, calibrated on a separate drive.
            // Match tools/turn_replay.py. Use km/h and degrees per second.
            turn=.530*rate+kmh*(.547*steer+.297*rotation)/200;
            ready=Math.abs(rotation)<=800 && Math.abs(rate)<=50 && Math.abs(turn)<=50 &&
                !(steer*rate<0 && Math.abs(steer)>30 && Math.abs(rate)>5);
        }
        at=ms;wheel=steer;yaw=rate;
    }
    boolean copy(LiveFeed.Fix f,long now){
        if(!ready || !LiveFeed.fresh(now,at,350) || !LiveFeed.fresh(f.at,at,350))return false;
        f.yaw=yaw;f.turn=turn;return true;
    }

    /** Reused for all targets on a single verified GPS step. */
    static final class Arc {
        private static final double RAD=Math.PI/180;
        private double east,north,sin,cos,heading,change,travel;
        void project(double leg,long ms,LiveFeed.Fix f){
            // The GPS chord is centred half a step behind the car. Advance
            // along a one-second arc, then project its outgoing tangent.
            double start=leg-f.yaw*ms*.0005;
            change=f.turn;
            heading=(start-change+360)%360;
            double mid=(start-change*.5)*RAD;
            double half=change*.5*RAD;
            travel=f.speed/3.6;
            double chord=travel*(half==0?1:Math.sin(half)/half);
            east=chord*Math.sin(mid);north=chord*Math.cos(mid);
            sin=Math.sin(heading*RAD);cos=Math.cos(heading*RAD);
        }
        // -1 = defer a diverging approach, +1 = turning onto the axis.
        int approach(double e,double n,int dir,int bearing,int course){
            double dx=e-east,dy=n-north;
            double along=dx*sin+dy*cos,side=Math.abs(dx*cos-dy*sin);
            double aim=Detector.delta(course-bearing);
            if(along>=6 && side<=8 && Detector.delta(heading-dir)<=15 &&
                    Detector.delta(heading-bearing)<aim && Math.abs(change)>=3)return 1;
            // Leave close warnings alone. On an S bend the next leg may
            // line up again. Require 10 s of approach left at current speed.
            if(along>10*travel && side>14 && side>along*.4 &&
                    Detector.delta(heading-bearing)>aim+10 && Math.abs(change)>=6)return -1;
            return 0;
        }
    }
}
