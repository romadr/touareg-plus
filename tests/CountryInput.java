package dozor;

public class CountryInput {
    private final Inputs in=new Inputs();
    public void fix(long when,long stamp,double y,double x,int used,double spread){
        in.feed.direct(when-1000,stamp-1,y,x,used,spread);
        in.feed.direct(when,stamp,y,x,used,spread);
    }
    public void report(){
        in.feed.navigation(11000,2,0,0,0,0,0);
        PositionHealth p=new PositionHealth();
        p.refresh(20000);
        String line=p.summary(53,38);
        assert line.contains("dsiAgeMs=9000") && line.contains("vwGap=10km+") && !line.contains("55.75");
        LiveFeed.Fix f=new LiveFeed.Fix();
        assert in.feed.take(20000,f)==1 && f.source==LiveFeed.GPS;
    }
    public void close(){in.close();}
}
