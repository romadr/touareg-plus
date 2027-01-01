package dozor;

import java.util.Vector;
import java.util.Hashtable;
import de.vw.mib.graphics.image.Image;
import de.vw.mib.datapool.ReadableDatapool;
import de.vw.mib.view.internal.CloneData;
import de.vw.mib.widgets.controller.WidgetController;
import de.vw.mib.widgets.event.OutEventListener;
import de.vw.mib.widgets.models.AbstractTextModel;
import de.vw.mib.widgets.models.WidgetModel;
import de.vw.mib.widgets.models.WidgetListModel;
import generated.de.vw.mib.nav.view.internal.Nom;

/**
 * A separate instance of the P2869 NAV_OPTIONS_MAIN skin layout. Only the
 * Dozor view uses this subclass. Never replace the navigator's handler.
 */
public final class CameraPage extends Nom implements PanelView {
    private final CameraApp app;
    private final Runnable back;
    private static final int RADAR=0,SOUND=1,TYPES=2,HOME=3,HUD=4,CLUSTER=5,MAPS=6;
    private int groupPage;
    private int section=HOME;
    private boolean laidOut;
    private final Resident owner;
    private boolean detached,preview;
    // Master 16 (E-Car) may be absent. Keep the eight sound controls on
    // every skin.
    private static final int FIRST=11, OPTIONAL=16-FIRST, ROWS=9, WIDTH=1010;
    private static final int UPDATE_DATA=-19, DIAG=-20, OPEN_RADAR=-12, START_STOP=-16, DEMO_RADAR=-17, DEMO_NAV=-18, DEMO_CLUSTER=-21;
    private static final int MAP_TP=-22,MAP_ALTERNATE=-23;
    private static final int[][] ACTIONS={
        {0,-SOUND,2,5,-TYPES,-MAPS,CameraApp.TOGGLE_ADAPTIVE,-CLUSTER}, {1,CameraApp.TOGGLE_THEME,7,4,3,14,6,15},
        {0,0,0,0,0,0,0,0}, {OPEN_RADAR,START_STOP,-HUD,DIAG},
        {CameraApp.TOGGLE_GUIDANCE,CameraApp.TOGGLE_HUD,CameraApp.HUD_MODE,DEMO_RADAR,DEMO_NAV,CameraApp.TOGGLE_SPEECH},
        {CameraApp.CLUSTER_RADAR_MODE,DEMO_CLUSTER}, {MAP_TP,MAP_ALTERNATE,UPDATE_DATA}
    };
    private static final String[] TITLES={"Радар","Голос и сигналы","Типы предупреждений","Touareg+","Проекция HUD","Подсказки на приборке","Базы радара"};
    private final Hashtable details=new Hashtable();
    private WidgetModel list;
    private boolean detailError;
    protected void initCloneData(CloneData cd){
        super.initCloneData(cd);
        if(cd==null || cd.widgets==null || cd.widgets.length!=4 || details.containsKey(cd))return;
        try {
            Image[] icons=null;
            try{icons=getImageArray(720);}catch(RuntimeException ignored){}
            RowDetail detail=new RowDetail(cd.widgets,icons);
            details.put(cd,detail);
            if(details.size()==1)if(dozor.Diagnostics.active())Resident.report("rich_row=attached checkbox="+detail.hasCheck());
        } catch(Throwable failure){
            if(!detailError)if(dozor.Diagnostics.active())Resident.report("rich_row=plain type="+failure.getClass().getName());
            detailError=true;
        }
    }
    private final Vector bindings=new Vector();
    public CameraPage(Resident session,Runnable back) {
        owner=session;app=session.application();this.back=back;
    }
    protected String getInternalName() { return "DOZOR_OPTIONS"; }

    // Suppress Nom's navigation actions and data bindings on this instance.
    protected void registerDpPropertyListenerOnInit() {}
    protected void deregisterDpPropertyListenerOnDeinit() {}
    protected void performInitialDatapoolUpdateOnActivate() {}
    protected void initialExecuteScripts() {}
    protected void initialExecuteScripts(CloneData cd) {}
    public void updateI18n(ReadableDatapool dp) { render(); }
    protected void registerOutEvents(CloneData cd) {
        if (cd==EACH_DESTINATION_CLONE_DATA || cd==cd0) {
            bind(cd0,4,-1);
            for (int i=0;i<ROWS;i++)
                for (CloneData item=cdMasterAtRootLevelIndex(FIRST+i);item!=null;item=item.next) bind(item,0,i);
        } else {
            for (int i=0;i<ROWS;i++) if (cd.master==cdMasterAtRootLevelIndex(FIRST+i)) bind(cd,0,i);
        }
        render();
    }
    protected void deregisterOutEvents(CloneData cd) {
        if (cd==EACH_DESTINATION_CLONE_DATA || cd==cd0) stopSample();
        if(cd!=null && cd!=cd0 && cd!=EACH_DESTINATION_CLONE_DATA && cd.master!=cd)details.remove(cd);
        for (int i=bindings.size()-1;i>=0;i--) {
            Binding b=(Binding)bindings.elementAt(i);
            if (cd==EACH_DESTINATION_CLONE_DATA || cd==cd0 || b.source==cd) {
                b.control.removeOutEventListener(b); bindings.removeElementAt(i);
            }
        }
    }
    private void stopSample(){
        if(section==HUD)owner.stopDemo();
        if(preview){owner.stop();preview=false;}
    }
    public void detach(){detached=true;deregisterOutEvents(cd0);details.clear();list=null;}
    public boolean attached(){return !detached && bindings.size()>1;}
    private void bind(CloneData cd,int index,int row) {
        if(cd==null || cd.widgets==null || index>=cd.widgets.length || cd.widgets[index]==null)return;
        WidgetController c=cd.widgets[index].getController();
        if (c==null) return;
        for (int i=0;i<bindings.size();i++)
            if (((Binding)bindings.elementAt(i)).control==c) return;
        Binding b=new Binding(cd,c,row);
        bindings.addElement(b); c.addOutEventListener(b);
    }
    private static void text(CloneData cd,String name,String value) {
        for (int i=0;i<cd.widgets.length;i++) {
            WidgetModel w=cd.widgets[i];
            if (w instanceof AbstractTextModel && name.equals(w.get_name())) ((AbstractTextModel)w).set_text(value);
        }
    }
    private String sample(Settings s) {
        if(s.voice==0)return "Проверка · звук выключен";
        if(s.volume==0)return "Проверка · громкость 0 %";
        if(preview) {
            String status=owner.audioStatus();
            if(status.length()>0)return status;
            if(!owner.playing())preview=false;
        }
        return "Проверить звук";
    }
    private String gps(){
        String label=app.gpsStatus();
        if("Нет движения".equals(label))return "GPS 3D · стоянка";
        if("GPS 3D · HDOP —".equals(label))return "GPS 3D";
        return label;
    }
    private String title(){
        if(section!=RADAR)return TITLES[section];
        String title=app.pageTitle();
        if(title.startsWith("Камеры"))title="Радар"+title.substring(6);
        return "Радар".equals(title) && app.settings().enabled?title+" · "+gps():title;
    }
    private static String toggle(String name,boolean enabled){
        return name+"\t"+(enabled?"Вкл.":"Выкл.");
    }
    private String[] captions(){
        if(section==TYPES)return AlertLimits.rows(app.settings().groups,groupPage);
        if(section==HUD){
            Settings options=app.settings();
            return new String[]{toggle("Ведение CarPlay",options.guidance),toggle("Радар на HUD",options.hud),
                "Режим показа\t"+app.hudModeLabel(),
                "Тест радара\t"+owner.demoLabel(1),"Тест навигации\t"+owner.demoLabel(2),
                toggle("Озвучивать манёвры",app.speakTurns())};
        }
        if(section==HOME){
            return new String[]{"Радар\t>","Start/Stop\t"+owner.startStopLabel(),"Проекция HUD\t>",
                "Расширенная диагностика\t"+owner.diagnosticsLabel()};
        }
        if(section==CLUSTER)return new String[]{"Показ подсказок\t"+app.clusterRadarLabel(),
            "Тест на приборке\t"+owner.demoLabel(HudDemo.CLUSTER)};
        if(section==MAPS)return new String[]{CameraApp.mapLabel(0)+"\t"+app.mapStatus(0),
            CameraApp.mapLabel(1)+"\t"+app.mapStatus(1),"Обновить "+CameraApp.mapLabel(0)+"\t"+app.updateLabel()};
        Settings s=app.settings();
        String voice=CameraApp.voiceLabel(s.voice);
        if(section==RADAR){
            return new String[]{toggle("Предупреждения",s.enabled),"Голос и сигналы\tНастроить  >",
                "Дальность\t"+s.distanceLabel(),
                "Сигнал при превышении\t"+(s.beeper?"+"+s.margin+" км/ч":"Выкл."),
                "Типы предупреждений\tВыбрать  >","Базы\t"+app.mapLabel()+"  >",
                toggle("Умная озвучка",app.adaptive()),"Подсказки на приборке\t"+app.clusterRadarLabel()+"  >"};
        }
        return new String[]{"Голос\t"+voice,"Схема сигналов\t"+(s.accent?"Акцент":"Звонкий"),
            sample(s),"Громкость\t"+s.volume+" %",toggle("Называть расстояние",s.sayDistance),
            toggle("Сигнал GPS",s.gpsVoice),toggle("Бипер при приближении",s.approach),
            toggle("Говорить «Камер нет»",s.passVoice)};
    }
    private void layout() {
        for(int i=0;i<cd0.widgets.length;i++){
            WidgetModel w=cd0.widgets[i];
            if(w instanceof WidgetListModel){
                WidgetListModel list=(WidgetListModel)w;
                int before=list.get_orientation();
                this.list=w;laidOut=true;
                // P2869 ORIENTATION_VERTICAL instead of VERTICAL_WRAP.
                list.set_orientation(0);
                if(dozor.Diagnostics.active())Resident.report("layout=column from="+before+" to="+list.get_orientation()+" width="+w.get_width());
                return;
            }
        }
    }
    private void row(CloneData item,String value,boolean wide) {
        WidgetModel[] group=item.widgets;
        if(group==null || group.length==0 || group[0]==null)return;
        boolean show=value!=null;
        group[0].set_visible(show);
        if(!show)return;
        RowDetail detail=(RowDetail)details.get(item);
        int split=value.indexOf('\t');
        String left=value;
        if(detail!=null){
            String right=split<0?"":value.substring(split+1);
            boolean binary=!wide && ("Вкл.".equals(right) || ("Выкл.".equals(right) && !value.startsWith("Сигнал при")));
            try{
                boolean diag=value.startsWith("Расширенная диагностика");
                detail.show(right,diag||binary,diag?owner.diagnosticsSelected():"Вкл.".equals(right),true,wide);
                if(split>=0)left=value.substring(0,split);
            }catch(Throwable ignored){detail=null;}
        }
        if(detail==null && split>=0)left=value.substring(0,split)+"     "+value.substring(split+1);
        // The template binds availability on the inner button separately.
        // Width of the label keeps the original 30 px on both sides.
        for(int j=0;j<group.length;j++){
            WidgetModel w=group[j];
            if(w==null)continue;
            boolean label="TextLabel".equals(w.get_name());
            int width=label?(detail!=null && split>=0?(wide?390:578):WIDTH-60):WIDTH;
            if(w.get_width()!=width)w.set_width(width);
            w.set_enabled(true);
            w.set_visible(true);
            if(label && w instanceof AbstractTextModel)((AbstractTextModel)w).set_text(left);
        }
    }
    private int rowIndex(int slot){
        if(slot<OPTIONAL)return slot;
        if(section==SOUND){
            for(int i=0;i<bindings.size();i++)
                if(((Binding)bindings.elementAt(i)).slot==OPTIONAL)return slot;
        }
        return slot==OPTIONAL?-1:slot-1;
    }
    public void render() {
        if(cd0==null || detached || !attached())return;
        if(!laidOut)layout();
        String[] labels=captions();
        text(cd0,"Title",title());
        for(int i=0;i<ROWS;i++){
            int index=rowIndex(i);
            int action=index>=0 && index<ACTIONS[section].length?ACTIONS[section][index]:0;
            boolean wide=action==START_STOP || action==UPDATE_DATA;
            for(CloneData item=cdMasterAtRootLevelIndex(FIRST+i);item!=null;item=item.next)
                row(item,index>=0 && index<labels.length?labels[index]:null,wide);
        }
    }
    private void navigate(int next){
        section=next;
        try{
            render();
            if(list!=null)RowDetail.top(list);
            if(dozor.Diagnostics.active())Resident.report("section="+TITLES[next]);
        }catch(Throwable failure){
            // A failed page must not be retried by every subsequent panel tick.
            if(dozor.Diagnostics.active())Resident.report("section_error="+next+" type="+failure.getClass().getName());
            section=HOME;
            render();
        }
    }
    private final class Binding implements OutEventListener {
        final CloneData source; final WidgetController control; final int slot;
        Binding(CloneData source,WidgetController control,int row) {
            this.source=source; this.control=control; slot=row;
        }
        private void event(String name) {
            if(detached || !(slot<0?"released":"buttonReleased").equals(name))return;
            if(slot<0){
                stopSample();
                if(section==HOME)back.run();
                else if(section==SOUND || section==TYPES || section==CLUSTER || section==MAPS)navigate(RADAR);
                else navigate(HOME);
                return;
            }
            int row=rowIndex(slot);
            if(row<0 || row>=ACTIONS[section].length)return;
            int action=ACTIONS[section][row];
            if(section==TYPES){
                if(row==AlertLimits.PAGE){
                    groupPage=1-groupPage;navigate(TYPES);
                }else{app.toggleGroup(groupPage*AlertLimits.PAGE+row);render();}
                return;
            }
            if(section==RADAR && action==-TYPES)groupPage=0;
            if(action==DEMO_RADAR || action==DEMO_NAV || action==DEMO_CLUSTER){
                owner.demoPress(action==DEMO_RADAR?HudDemo.RADAR:action==DEMO_NAV?HudDemo.NAV:HudDemo.CLUSTER);
                render();return;
            }
            if(action==DIAG){owner.toggleDiagnostics();render();return;}
            if(action==UPDATE_DATA){app.startUpdate();render();return;}
            if(action==MAP_TP || action==MAP_ALTERNATE){app.chooseMap(action==MAP_TP?0:1);render();return;}
            if(action==START_STOP){
                owner.cycleStartStop();
                render();return;
            }
            if(action==OPEN_RADAR){navigate(RADAR);return;}
            stopSample();
            if(action<0){navigate(-action);return;}
            Settings s=app.settings();
            if(action==7 && (s.voice==0 || s.volume==0)){render();return;}
            if(action==7)preview=true;
            app.select(action);
            render();
        }
        public void outHMIEventFired(String n) { event(n); }
        public void outListItemEventFired(String n,int a,int b,int c,int d,String str,long id) { event(n); }
        public void outIntegerEventFired(String n,int v) {}
        public void outBooleanEventFired(String n,boolean v) {}
        public void outStringEventFired(String n,String v) {}
        public void outPointEventFired(String n,int a,int b,int c,int d) {}
        public void outSpellerEventFired(String n,String a,int b,int c,int d) {}
    }
}
