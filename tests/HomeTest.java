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
    void buildPage() throws Exception {
        Resident r=new Resident(Resident.HOME,new TripLog());
        r.app=new CameraApp(Resident.HOME,r);
        page=new CameraPage(r,()->{throw new AssertionError();});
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
        assert labels[5].text.equals("Обновить базу") && values[5].text.equals("SD / Интернет");
        assert labels[6].text.equals("Умная озвучка") && checks[6].visible;
        Object quiet=checks[6].image;
        rows[6].press();assert checks[6].image!=quiet;
        rows[6].press();assert checks[6].image==quiet;
        assert values[1].x==618 && values[1].width==362 && values[2].width==362;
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
    public static void main(String[] args)throws Exception{new HomeTest().run();}
}
