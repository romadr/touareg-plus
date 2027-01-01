package dozor;

import de.vw.mib.asl.api.system.ASLSystemFactory;
import de.vw.mib.asl.framework.api.dsiproxy.*;
import de.vw.mib.graphics.image.*;
import de.vw.mib.view.internal.CloneData;
import de.vw.mib.widgets.models.WidgetModel;
import generated.de.vw.mib.nav.view.internal.Nom;

/** Root controls share native rows with Radar and HUD when switching pages. */
public final class HomeTest extends PlusTest {
    final DetailFixture[] labels=new DetailFixture[8],values=new DetailFixture[8],checks=new DetailFixture[8];
    int requests;
    private Resident resident;
    void buildPage() throws Exception {
        resident=new Resident(Resident.HOME,new TripLog());
        resident.app=new CameraApp(Resident.HOME,resident);
        page=new CameraPage(resident,()->{throw new AssertionError();});
        title=new Button("Title");back=new Button("Button_Close");
        CloneData root=new CloneData();
        root.widgets=new WidgetModel[]{new ListRow("WidgetList").widget,null,null,title.widget,back.widget};
        Nom.icons=new Image[18];
        for(int i=0;i<18;i++)Nom.icons[i]=new Image(new ScaleImage());
        int[] masters={11,12,13,14,15,17,18,19};
        for(int i=0;i<masters.length;i++){
            CloneData child=new CloneData();
            ListRow item=new ListRow("ListItem_Opt"),button=new ListRow("Button_Opt");
            DetailFixture bg=new DetailFixture(),text=new DetailFixture();bg.name="Background";
            child.widgets=new WidgetModel[]{item.widget,button.widget,bg,text};
            button.kids=new WidgetModel[]{bg,text};
            page.simulated[masters[i]]=child;page.initCloneData(child);
            rows[i]=item;labels[i]=text;
            values[i]=(DetailFixture)button.kids[2];checks[i]=(DetailFixture)button.kids[3];
        }
        page.simulate(root);page.registerOutEvents(root);
    }
    void home(String start){
        assert title.text.equals("Touareg+");
        String[] names={"Радар","Start/Stop","Проекция HUD"};
        String[] expected={">",start,">"};
        for(int i=0;i<8;i++){
            assert rows[i].visible==(i<4);
            if(i==3){
                assert labels[3].text.equals("Расширенная диагностика") && checks[3].visible;
                assert values[3].text.equals("Выкл."):values[3].text;
            }
            if(i>=3)continue;
            boolean wide=i==1;
            assert rows[i].enabled && labels[i].text.equals(names[i]);
            assert values[i].visible && !checks[i].visible && values[i].text.equals(expected[i]):values[i].text;
            assert labels[i].width==(wide?390:578);
            assert values[i].x==(wide?430:618) && values[i].width==(wide?550:362);
        }
    }
    void run()throws Exception{
        ASLSystemFactory.instance=this;
        DSIProxyFactory.other=()->{requests++;return mock(DSIProxy.class);};
        buildPage();
        String initial="Откл. при старте";
        home(initial);
        java.util.List<Integer> events=new java.util.ArrayList<>();
        de.vw.mib.event.dispatcher.SystemEventDispatcher vw=events::add;
        de.vw.mib.asl.framework.internal.framework.ServiceManager.eventDispatcher=vw;
        vwcn.CarNetWelcome.install();
        var filter=de.vw.mib.asl.framework.internal.framework.ServiceManager.eventDispatcher;
        assert filter!=vw;
        vwcn.CarNetWelcome.install();
        assert de.vw.mib.asl.framework.internal.framework.ServiceManager.eventDispatcher==filter;
        filter.createAndSubmitHMIEvent(1310037);
        filter.createAndSubmitHMIEvent(1310038);
        filter.createAndSubmitHMIEvent(1310039);
        assert events.equals(java.util.List.of(1310037,1310039));
        vwcn.CarNetWelcome.remove();
        assert de.vw.mib.asl.framework.internal.framework.ServiceManager.eventDispatcher==vw;
        Object initialCheck=checks[3].image;
        rows[3].press();
        assert checks[3].image!=initialCheck && values[3].text.equals("Ждём USB/SD");
        rows[3].press();home(initial);
        for(String mode:new String[]{"Не влиять",initial}){
            rows[1].press();home(mode);
        }
        for(int i=0;i<100;i++)page.render();
        rows[0].press();
        assert labels[5].text.equals("Базы") && values[5].text.equals("Openspeedcam  >");
        rows[5].press();
        assert title.text.equals("Базы радара") && labels[0].text.equals("Openspeedcam") && labels[1].text.equals("Альт.");
        assert labels[2].text.equals("Обновить Openspeedcam") && values[2].text.equals("SD / Интернет");
        if(new Store(Resident.HOME).hasAlternateMap()){
            rows[1].press();
            awaitMap(1,"Альт.");
            CameraApp saved=new CameraApp(Resident.HOME,resident);
            assert saved.mapLabel().equals("Альт.");
            saved.close();
            rows[0].press();
            awaitMap(0,"Openspeedcam");
        }
        back();
        assert labels[6].text.equals("Умная озвучка") && checks[6].visible;
        Object quiet=checks[6].image;
        rows[6].press();assert checks[6].image!=quiet;
        rows[6].press();assert checks[6].image==quiet;
        assert labels[7].text.equals("Подсказки на приборке") && values[7].text.equals("Выкл.  >") && !checks[7].visible;
        assert values[1].x==618 && values[1].width==362 && values[2].width==362;
        rows[7].press();
        assert title.text.equals("Подсказки на приборке") && labels[0].text.equals("Показ подсказок");
        assert labels[1].text.equals("Тест на приборке") && values[1].text.equals("Запустить");
        for(String mode:new String[]{"Вкл.","Выкл."}){
            rows[0].press();
            assert values[0].text.equals(mode) && checks[0].visible;
            CameraApp saved=new CameraApp(Resident.HOME,resident);
            assert saved.clusterRadarLabel().equals(mode);
            saved.close();
        }
        var oldChoice=java.nio.file.Path.of("internal/app/touareg-radar/cluster-radar-mode");
        java.nio.file.Files.writeString(oldChoice,"2");
        CameraApp migrated=new CameraApp(Resident.HOME,resident);
        assert migrated.clusterRadarEnabled();
        migrated.close();
        java.nio.file.Files.writeString(oldChoice,"0");
        rows[1].press();assert values[1].text.equals("Отмена");
        back();assert title.text.startsWith("Радар") && resident.demoLabel(HudDemo.CLUSTER).equals("Отмена");
        rows[7].press();rows[1].press();assert values[1].text.equals("Запустить");
        back();
        clusterPublication();
        back();home(initial);
        rows[2].press();assert title.text.equals("Проекция HUD");
        back();home(initial);
        // No E-Car master. All eight sound controls still fit.
        rows[0].press();rows[1].press();
        assert title.text.equals("Голос и сигналы");
        assert labels[0].text.equals("Голос") && values[0].text.equals("Светлана");
        assert labels[1].text.equals("Схема сигналов") && values[1].text.equals("Звонкий");
        assert labels[5].text.equals("Сигнал GPS") && labels[7].text.equals("Говорить «Камер нет»");
        rows[1].press();assert values[1].text.equals("Акцент");
        for(String voice:new String[]{"Дмитрий","Только сигналы","Без звука","Светлана"}){
            rows[0].press();assert values[0].text.equals(voice) && values[1].text.equals("Акцент");
        }
        rows[1].press();assert values[1].text.equals("Звонкий");
        Image previous=checks[7].image;
        rows[7].press();assert checks[7].image!=previous;
        rows[7].press();assert checks[7].image==previous;
        back();back();home(initial);
        page.detach();
        assert reads==0 && requests==0 && commands==0 && signal==null && vehicle==null;
        System.out.println("PASS four root rows, automatic Car-Net filter, diagnostics, data update, Start/Stop, Radar and HUD back paths, 100 renders without vehicle queries");
    }
    private void awaitMap(int source,String name)throws Exception{
        for(int i=0;i<500 && !resident.app.mapStatus(source).equals("Используется");i++)Thread.sleep(10);
        assert resident.app.mapLabel().equals(name) && resident.app.mapStatus(source).equals("Используется"):
            resident.app.mapStatus(source);
    }

    private static void clusterPublication()throws Exception{
        java.nio.file.Path file=java.nio.file.Files.createTempFile("radar",".test");
        try {
            java.nio.file.Files.delete(file);
            ClusterRadar output=new ClusterRadar(file.toFile());
            int arrow=(1<<17)|(2<<11)|511;
            output.flush(10000,0,0);
            assert !java.nio.file.Files.exists(file);
            output.offer(60,324,10000);
            output.flush(10000,arrow,1240);
            assert java.nio.file.Files.readString(file).equals(arrow+" 61 320 10000 1240\n");
            output.flush(10100,arrow,985);
            assert java.nio.file.Files.readString(file).equals(arrow+" 61 320 10000 1240\n");
            output.flush(10250,arrow,985);
            assert java.nio.file.Files.readString(file).equals(arrow+" 61 320 10250 985\n");
            output.offer(60,301,10700);
            output.flush(11050,0,0);
            assert java.nio.file.Files.readString(file).equals("0 61 300 11050 0\n");
            output.flush(12901,arrow,0);
            assert java.nio.file.Files.readString(file).equals(arrow+" 0 0 12901 0\n");
            output.offer(0,9,13000);
            output.flush(13151,0,0);
            assert java.nio.file.Files.readString(file).equals("0 1 10 13151 0\n");
            output.offer(0,0,13152);
            output.flush(13152,0,0);
            assert !java.nio.file.Files.exists(file);
        }finally{java.nio.file.Files.deleteIfExists(file);}
    }
    public static void main(String[] args)throws Exception{new HomeTest().run();}
}
