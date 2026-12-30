package vwcn;

import java.io.File;
import java.io.FileInputStream;
import java.util.StringTokenizer;

/** The iAP2 route snapshot is separate from the cluster video stream. */
public final class PhoneTurn {
    private static final File STATE=new File("/tmp/cluster_cp.state");
    public final int index,metres,type,next,gapMetres,epoch;
    public final boolean metric,lanes;
    final int tile;
    final String caption,direction,geometry;
    private PhoneTurn(int i,int distance,int key,String text,String action,String geometry,boolean metric,int gap,int generation){
        epoch=generation;
        this.metric=metric;gapMetres=gap;
        type=(key>>11)&63;next=key>>18;
        lanes=geometry.length()>1 && geometry.charAt(0)+1<geometry.length() &&
            geometry.charAt(geometry.charAt(0)+1)>1;
        this.geometry=geometry;
        index=i;metres=distance;tile=key;caption=text;direction=action;
    }
    public int clusterArrow(){return tile&0x3ffff;}
    public static boolean straight(int type){return type==3 || type==5 || type==11;}
    private static String name(int t){
        switch(t){
            case 1:case 20:return "Налево";
            case 2:case 21:return "Направо";
            case 3:case 5:case 11:return "Прямо";
            case 4:case 18:case 26:return "Разворот";
            case 6:return "На круг";
            case 7:return "С круга";
            case 8:return "Съезд";
            case 9:return "Слияние";
            case 10:case 12:case 27:return "Прибытие";
            case 13:case 52:return "Левее";
            case 14:case 53:return "Правее";
            case 15:return "На паром";
            case 16:return "С парома";
            case 17:return "Смена парома";
            case 51:return "Смена трассы";
            case 19:return "Разв. на кр.";
            case 22:return "Съезд слева";
            case 23:return "Съезд справа";
            case 24:return "Цель слева";
            case 25:return "Цель справа";
            case 47:return "Резк. влево";
            case 48:return "Резк. вправо";
            case 49:return "Плав. влево";
            case 50:return "Плав. вправо";
            default:return t>=28 && t<=46?"Съезд "+(t-27):null;
        }
    }
    // The native writer emits unsigned decimal fields on their own lines.
    // Avoid constructing a search string and a substring for every number.
    // Leave signed, padded and oversized values to the original VW reader.
    private static long value(String data,String key){
        int pos=0;
        while((pos=data.indexOf(key,pos+1))>=0){
            int end=pos+key.length();
            if(data.charAt(pos-1)!='\n' || end>=data.length() || data.charAt(end)!=':')continue;
            int first=end+3;
            if(first>=data.length() || data.charAt(end+1)!='n' || data.charAt(end+2)!=':')
                return Y5.number(data,key);
            long n=0;
            for(int i=first;i<data.length();i++){
                char c=data.charAt(i);
                if(c=='\n')return i==first?-1:n;
                if(c<'0' || c>'9' || n>Integer.MAX_VALUE/10)break;
                n=n*10+(c-'0');
            }
            return Y5.number(data,key);
        }
        return -1;
    }
    private static int number(String data,String key,int max){
        long value=value(data,key);
        return value<0 || value>max?-1:(int)value;
    }
    static PhoneTurn parse(String data){
        if(data==null || !data.endsWith("\n") || !"true".equals(Y5.field(data,"session_active")) ||
            value(data,"route_state")!=1 || value(data,"source_supports_rg")!=1)return null;
        int slot=number(data,"current_slot",15),count=number(data,"slot_count",16);
        int distance=number(data,"dist_to_maneuver",999999);
        if(distance<0 || value(data,"distance_known")==0)return null;
        int epoch=number(data,"route_epoch",Integer.MAX_VALUE);
        int head=number(data,"head_index",65534);
        if(epoch>=0 && head<0)return null;
        if(slot<0 || count<=slot){
            // An authoritative new head may precede its 5202 description.
            // Keep only the live distance. Never manufacture an arrow or voice.
            if(epoch>=0 && head>=0 && count==0 && distance>0)
                return new PhoneTurn(head,distance,0,"По маршруту",null,"",false,-1,epoch);
            return null;
        }
        String prefix="slot_"+slot+"_";
        int type=number(data,prefix+"type",53),index=number(data,prefix+"iap_idx",65534);
        String action=name(type);
        if(index<0 || action==null || epoch>=0 && head!=index)return null;
        int junction=number(data,prefix+"junction_type",1);
        int side=number(data,prefix+"driving_side",1);
        boolean circle=junction==1 || type==6 || type==7 || type==19 || type>=28 && type<=46;
        int angle=511;
        if(circle || type==1 || type==2 || type==3 || type>=47 || type==8 || type==9){
            angle=angle(Y5.field(data,prefix+"exit_angle"));
        }
        if(side<0)side=0; // P2869 European right-hand traffic.
        String label=HudText.clean(Y5.field(data,prefix+"road"));
        if(label.length()==0)label=HudText.description(HudText.clean(Y5.field(data,prefix+"description")));
        label=HudText.road(label);
        if(label.length()==0)label=action;
        int next=0,gap=-1;
        if(!circle && slot+1<count && distance<300){
            String second="slot_"+(slot+1)+"_";
            int other=number(data,second+"iap_idx",65534);
            int t=number(data,second+"type",53);
            if(other>=0 && other!=index && number(data,second+"junction_type",1)==0 &&
               (t==1 || t==2 || t==3 || t==13 || t==14 || t==20 || t==21 ||
                t==22 || t==23 || t>=47 && t<=50 || t==52 || t==53))next=t;
            int after=number(data,second+"distance",999999);
            if(next!=0 && after>distance && number(data,prefix+"distance",999999)==distance)
                gap=after-distance;
        }
        String geometry=geometry(data,prefix);
        int tile=next<<18 | 1<<17 | type<<11 | (circle?1024:0) | side<<9 | angle;
        // On the metric Yandex stream 2.5 km arrives as 2500 with unit 0.
        // Never multiply the numeric distance by the display unit.
        long units=value(data,"dist_to_maneuver_units");
        return new PhoneTurn(index,distance,tile,label,action,geometry,
            units==2 || units==0 && distance>=1000,gap,epoch);
    }
    // Pack bounded, non-textual geometry as unsigned 16-bit values. The renderer
    // gets no street or destination names. Missing lane records suppress the whole strip.
    private static int angle(String v){
        if(v.length()>0)try{
            int a=Integer.parseInt(v);
            if(a>=-180 && a<=180)return a+180;
        }catch(NumberFormatException invalid){}
        return 511;
    }
    private static void angles(StringBuffer values,String csv,int limit){
        int offset=values.length();
        values.append((char)0);
        StringTokenizer parts=new StringTokenizer(csv,",");
        while(parts.hasMoreTokens() && values.length()-offset<=limit){
            int a=angle(parts.nextToken().trim());
            if(a!=511)values.append((char)a);
        }
        values.setCharAt(offset,(char)(values.length()-offset-1));
    }
    private static String geometry(String data,String prefix){
        String arms=Y5.field(data,prefix+"junction_angles");
        boolean show="true".equals(Y5.field(data,"lane_active")) &&
            !("true".equals(Y5.field(data,"lane_guidance_showing_known")) && value(data,"lane_guidance_showing")!=1);
        int count=show?number(data,"lane_count",8):0;
        if(count<1 && arms.length()==0)return "";
        StringBuffer out=new StringBuffer(48);
        angles(out,arms,16);
        out.append((char)0);
        int start=out.length();
        if(count>0){
            for(int i=0;i<count;i++){
                String key="lane_"+i+"_";
                int pos=number(data,key+"pos",65534),status=number(data,key+"status",2);
                int dir=angle(Y5.field(data,key+"dir"));
                if(pos<0 || status<0)return out.substring(0,start);
                out.append((char)pos).append((char)status).append((char)dir);
                int offset=out.length();
                angles(out,Y5.field(data,key+"angles"),16);
                if(dir==511 && out.length()==offset+1)return out.substring(0,start);
            }
            out.setCharAt(start-1,(char)count);
        }
        return out.toString();
    }

    // QNX can report the same size and mtime for different generations.
    // Reuse the bytes, never a decoded turn based on metadata alone.
    private static byte[] buffer;
    static final int MAX_AGE=5000;
    static long lastStamp;
    static boolean gap;
    static long changingSince=-1;
    private static int priorHead=-1,priorEpoch=-1;
    static void reset(){
        gap=false;changingSince=-1;lastStamp=0;priorHead=priorEpoch=-1;
    }
    private static PhoneTurn interrupted(){
        gap=true;return null;
    }
    private static boolean stopped(String data){
        return data.indexOf("\nsession_active:b:false\n")>=0 ||
            data.indexOf("\nroute_state:n:0\n")>=0 || data.indexOf("\nroute_state:n:2\n")>=0 ||
            data.indexOf("\nsource_supports_rg:n:0\n")>=0;
    }
    // Keep diagnostics numeric. Never retain a route snapshot or copy road
    // names into the log. This also reports periods with zero usable turns.
    private static String lastInput;
    private static long inputAt;
    private static int inputSession;
    static void failed(long now,Throwable cause){
        if(dozor.Diagnostics.active())trace("error type="+cause.getClass().getName(),now,0,-1,null);
    }
    private static void trace(String reason,long now,long stamp,long size,String data){
        if(!dozor.Diagnostics.active())return;
        int session=dozor.Diagnostics.sessionNumber();
        if(session==inputSession && now>=inputAt &&
                now-inputAt<(reason.equals(lastInput)?10000:500))return;
        inputSession=session;lastInput=reason;inputAt=now;
        String s="DZ1 route_input="+reason+" bytes="+size+" ageMs="+(stamp>0?now-stamp:-1);
        if(data!=null)s+=" seq="+value(data,"snapshot_seq")+" openFailures="+value(data,"open_failures")+
            " requests="+value(data,"start_requests")+" result="+value(data,"start_result")+
            " updates="+value(data,"update_count")+" desc="+value(data,"description_count")+
            " state="+value(data,"route_state")+" support="+value(data,"source_supports_rg")+
            " known="+value(data,"distance_known")+" rejected="+value(data,"rejected_frames")+
            " errors="+value(data,"publish_errors");
        dozor.Diagnostics.event(s);
    }
    static PhoneTurn read(long now){
        gap=false;
        for(int i=0;i<2;i++){
            long stamp=STATE.lastModified(),size=STATE.length();
            if(stamp<=0 || stamp-now>250 || now-stamp>MAX_AGE || size>16384){
                trace(stamp<=0?"missing":size>16384?"oversize":stamp>now?"future":"stale",now,stamp,size,null);
                reset();return null;
            }
            if(size==0){trace("empty",now,stamp,size,null);return interrupted();}
            try{
                if(buffer==null || buffer.length<size)buffer=new byte[Math.max(2048,(int)size)];
                FileInputStream stream=new FileInputStream(STATE);
                int length=0;
                try{
                    while(length<size){
                        int n=stream.read(buffer,length,(int)size-length);
                        if(n<=0)break;
                        length+=n;
                    }
                    if(stream.read()!=-1){trace("changed",now,stamp,size,null);continue;}
                }finally{stream.close();}
                if(length!=size){trace("changed",now,stamp,size,null);continue;}
                String data=new String(buffer,0,length,"UTF-8");
                long seq=value(data,"snapshot_seq");
                if(buffer[length-1]!=10 || seq>=0 && (seq==0 || seq!=value(data,"snapshot_end"))){
                    trace("partial",now,stamp,size,null);return interrupted();
                }
                if(stopped(data)){
                    trace("inactive",now,stamp,size,data);reset();return null;
                }
                if(data.indexOf("\ncurrent_slot:")<0){trace("partial",now,stamp,size,null);return interrupted();}
                PhoneTurn p=parse(data);
                trace(p==null?"pending":p.type==0?"distance":"turn",now,stamp,size,data);
                int epoch=p==null?number(data,"route_epoch",Integer.MAX_VALUE):p.epoch;
                int head=p!=null && epoch>=0?p.index:number(data,"head_index",65534);
                if(dozor.Diagnostics.active() && Y5.number(data,"route_state")==1)
                    dozor.Diagnostics.event("DZ1 route t="+now+" seq="+seq+" epoch="+epoch+
                        " head="+head+" slot="+Y5.number(data,"current_slot")+
                        " kind="+(p==null?-1:p.type)+" m="+Y5.number(data,"dist_to_maneuver")+
                        " unit="+Y5.number(data,"dist_to_maneuver_units")+
                        " updates="+Y5.number(data,"update_count")+" desc="+Y5.number(data,"description_count")+
                        " index="+Y5.number(data,"last_description")+" extra="+Y5.number(data,"extra_frames")+
                        " deferred="+Y5.number(data,"deferred_distances")+
                        " rejected="+Y5.number(data,"rejected_frames")+" errors="+Y5.number(data,"publish_errors"));
                // A different head briefly carried the previous countdown.
                // Keep the HUD session alive without authorizing any old cue.
                if(p==null && epoch>=0 && epoch==priorEpoch && head>=0 &&
                        Y5.number(data,"distance_pending")==1){
                    if(changingSince<0)changingSince=now;
                    if(now>=changingSince && now-changingSince<450)return interrupted();
                    reset();return null;
                }
                changingSince=-1;
                if(p==null){
                    if(Y5.number(data,"route_state")==1 && epoch==priorEpoch &&
                        (epoch<0 || head>=0 && head==priorHead))return interrupted();
                    reset();return null;
                }
                priorHead=p.index;priorEpoch=p.epoch;
                lastStamp=Math.min(stamp,now);
                return p;
            }catch(java.io.IOException unavailable){trace("io",now,stamp,size,null);break;}
        }
        return interrupted();
    }
}
