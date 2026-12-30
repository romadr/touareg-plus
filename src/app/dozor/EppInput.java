package dozor;

import de.esolutions.fw.comm.asi.navigation.esoposproviderfull.*;
import de.esolutions.fw.comm.asi.navigation.esoposproviderfull.impl.EsoPosProviderFullProxy;
import de.esolutions.fw.comm.core.Proxy;
import de.esolutions.fw.comm.core.IProxyListener;
import de.esolutions.fw.comm.agent.Agent;

/** A private EPP client like the stock GPS time consumer. No global activation,
 * no changes to other clients, no predicted coordinates or NMEA capture. */
final class EppInput implements LiveFeed.Input, EsoPosProviderFullReply, IProxyListener {
    private final LiveFeed feed;
    private volatile Proxy connection;
    private EsoPosProviderFullProxy client;
    private Agent agent;
    private volatile boolean changed=true;
    private volatile long lastPosition=System.currentTimeMillis();
    private boolean configured;
    EppInput(LiveFeed target){feed=target;}
    void open() throws Exception {
        client=new EsoPosProviderFullProxy(0,this);
        connection=client.getProxy();
        agent=Agent.getAgent();
        agent.registerProxyListener(connection,this);
        if(!connection.connectAsync() && !connection.isAlive())throw new IllegalStateException();
    }
    void refresh() throws Exception {
        Proxy p=connection;
        if(p==null)return;
        if(!p.isAlive()){configured=false;feed.noGps();return;}
        if(!configured || changed){
            changed=false;
            // Same private profile as arc.ot.gps.GpsProxy and AsiGPSTime.
            client.setConfig(new sConfig(1000,0,0,0,true,false,false));
            configured=true;
        }
    }
    public void proxyStateChanged(Proxy p,int state){
        if(p==connection)changed=true;
    }
    public void updateState(int state){
        if(connection!=null && (state==0 || state==3 || state==4))feed.noGps();
    }
    public void updatePosition(sPosition p,String[] unused){
        if(connection==null)return;
        long now=System.currentTimeMillis();
        lastPosition=now;
        if(p==null){feed.noGps();return;}
        try {
            feed.direct(now,p.getTimestamp(),p.getLatitude(),p.getLongitude(),
                        p.getNumSatInUse(),p.getHorzStdDev());
        } catch(Throwable missing){feed.noGps();}
    }
    boolean silent(long now,long limit){return !LiveFeed.fresh(now,lastPosition,limit);}
    public void updatezFASData(sZFAS unused){}
    public void updateASIVersion(String version,boolean valid){}
    public void close(){
        Proxy p=connection;connection=null;
        if(p==null)return;
        try{agent.unregisterProxyListener(p,this);}catch(Throwable ignored){}
        try{p.disconnectAsync();}catch(Throwable ignored){}
        feed.noGps();
    }
}
