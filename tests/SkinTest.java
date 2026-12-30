package dozor;

import de.vw.mib.asl.api.system.ASLSystemFactory;
import de.vw.mib.view.internal.CloneData;
import de.vw.mib.widgets.models.WidgetModel;
import generated.de.vw.mib.nav.view.internal.Nom;

/** Run 43 used PageFactory's child loader. An equal package name alone grants no access. */
public final class SkinTest extends PlusTest {
    void run() throws Exception {
        ASLSystemFactory.instance=this;
        Resident r=new Resident(Resident.HOME,new TripLog());
        r.app=new CameraApp(Resident.HOME,r);
        Class<?> skin=PageFactory.forSkin(Nom.class);
        assert skin.getClassLoader()!=Resident.class.getClassLoader();
        PanelView view=(PanelView)skin.getConstructor(Resident.class,Runnable.class)
            .newInstance(r,(Runnable)()->{throw new AssertionError();});
        Nom template=(Nom)view;
        title=new Button("Title");back=new Button("Button_Close");
        CloneData root=new CloneData();
        root.widgets=new WidgetModel[]{new ListRow("WidgetList").widget,null,null,title.widget,back.widget};
        int[] masters={11,12,13,14,15,17,18,19};
        Button[] labels=new Button[8];
        for(int i=0;i<8;i++){
            CloneData child=new CloneData();
            rows[i]=new Button("ListItem_Opt");
            labels[i]=new Button("TextLabel");
            child.widgets=new WidgetModel[]{rows[i].widget,new Button("Button_Opt").widget,
                new Button("Background").widget,labels[i].widget};
            template.simulated[masters[i]]=child;
        }
        template.simulate(root);
        var bind=skin.getDeclaredMethod("registerOutEvents",CloneData.class);
        bind.setAccessible(true);
        bind.invoke(view,root);
        assert title.text.equals("Touareg+");
        assert labels[3].text.startsWith("Расширенная диагностика");
        rows[3].press();assert r.diagnosticsSelected();
        rows[3].press();assert !r.diagnosticsSelected();
        // Reserve the load so the menu can be checked deterministically before publication.
        assert r.app.reserveLoad() && !r.app.needsDatabase();
        try{
            String settings=r.app.settings().toString();
            r.app.select(8);
            assert settings.equals(r.app.settings().toString());
            rows[0].press();view.render();
            assert title.text.startsWith("Радар") && labels[0].text.contains("Предупреждения") && rows[7].visible;
            assert labels[7].text.startsWith("Подсказки на приборке") && labels[7].text.contains("Выкл.");
            rows[7].press();assert title.text.equals("Подсказки на приборке");
            assert labels[0].text.startsWith("Показ подсказок") && labels[1].text.startsWith("Тест на приборке");
            rows[1].press();assert r.demoLabel(HudDemo.CLUSTER).equals("Отмена");
            rows[1].press();assert r.demoLabel(HudDemo.CLUSTER).equals("Запустить");
            back();assert title.text.startsWith("Радар");
            rows[4].press();assert title.text.equals("Типы предупреждений");
            assert labels[0].text.startsWith("Камеры и участки") && labels[1].text.startsWith("Камеры на светофорах");
            assert labels[2].text.startsWith("Ограничения скорости") && labels[3].text.startsWith("Населённые пункты");
            for(int page=0;page<2;page++){
                assert labels[7].text.contains((page+1)+" из 2");
                if(page==1)assert labels[0].text.startsWith("Неровности") && labels[1].text.startsWith("Ж/д переезды");
                for(int i=0;i<7;i++){
                    assert rows[i].visible && labels[i].text.endsWith("Вкл."):labels[i].text;
                    rows[i].press();assert labels[i].text.endsWith("Выкл.");
                    assert r.app.settings().groups==(AlertLimits.ALL^(1<<(7*page+i)));
                    rows[i].press();assert r.app.settings().groups==AlertLimits.ALL;
                }
                rows[7].press();
            }
            assert labels[7].text.contains("1 из 2");
            rows[7].press();
            back();assert title.text.startsWith("Радар");
            back();
            assert title.text.equals("Touareg+") && labels[1].text.contains("Start/Stop");
            assert rows[1].enabled && rows[2].enabled && rows[2].visible && rows[3].visible && !rows[4].visible;
            assert labels[1].text.endsWith("Откл. при старте") && !labels[1].text.contains(">");
            locked=true;rows[1].press();locked=false;
            assert labels[1].text.endsWith("Откл. при старте") && labels[2].text.contains("Проекция HUD");
            for(String mode:new String[]{"Не влиять","Откл. при старте"}){
                rows[1].press();view.render();
                assert title.text.equals("Touareg+") && labels[1].text.endsWith(mode):labels[1].text;
                assert rows[2].visible && labels[2].text.contains("Проекция HUD");
            }
            assert title.text.equals("Touareg+") && labels[2].text.contains("Проекция HUD");
            rows[2].press();assert title.text.equals("Проекция HUD");
            assert labels[0].text.contains("Ведение CarPlay") && labels[1].text.contains("Радар на HUD");
            assert labels[2].text.startsWith("Режим показа") && labels[2].text.endsWith("Поочерёдно");
            for(String label:new String[]{"Адаптивный","Всегда пополам","Поочерёдно"}){
                rows[2].press();
                assert labels[2].text.endsWith(label) && r.app.hudModeLabel().equals(label);
                CameraApp restored=new CameraApp(Resident.HOME,r);
                assert restored.hudModeLabel().equals(label);
                assert restored.settings().toString().equals(r.app.settings().toString());
                restored.close();
            }
            assert labels[3].text.contains("Тест радара") && labels[4].text.contains("Тест навигации");
            assert rows[5].visible && labels[5].text.contains("Озвучивать манёвры") && labels[5].text.endsWith("Выкл.");
            rows[3].press();assert r.demoLabel(1).equals("Отмена");
            rows[3].press();assert r.demoLabel(1).equals("Запустить");
            rows[4].press();assert r.demoLabel(2).equals("Отмена");
            back();assert r.demoLabel(2).equals("Запустить");
            rows[2].press();assert title.text.equals("Проекция HUD");
            boolean first=r.app.settings().guidance, signs=r.app.settings().hud;
            rows[0].press();assert r.app.settings().guidance!=first && r.app.settings().hud==signs;
            rows[1].press();assert r.app.settings().hud!=signs && r.app.settings().guidance!=first;
            rows[0].press();rows[1].press();
            rows[5].press();
            assert labels[5].text.endsWith("Вкл.");
            rows[5].press();assert labels[5].text.endsWith("Выкл.");
            assert title.text.equals("Проекция HUD") && r.demoLabel(2).equals("Запустить");
            assert r.app.settings().hud==signs && r.app.settings().guidance==first;
            back();assert title.text.equals("Touareg+");
            rows[0].press();view.render();
            assert labels[2].text.startsWith("Дальность") && labels[3].text.startsWith("Сигнал при превышении");
            assert labels[4].text.contains("Типы предупреждений");
            assert labels[5].text.startsWith("Базы") && rows[5].visible;
            rows[5].press();view.render();
            assert title.text.equals("Базы радара") && labels[1].text.startsWith("Альт.");
            back();
            assert rows[6].visible && labels[6].text.startsWith("Умная озвучка");
            rows[6].press();assert r.app.adaptive();
            rows[6].press();assert !r.app.adaptive();
            assert rows[7].visible && labels[7].text.startsWith("Подсказки на приборке");
            assert title.text.startsWith("Радар") && r.app.settings().hud==signs;
            rows[1].press();view.render();
            assert labels[0].text.contains("Светлана") && labels[1].text.contains("Звонкий");
            rows[1].press();assert labels[1].text.contains("Акцент");
            rows[1].press();back();
            rows[4].press();view.render();
            assert labels[4].text.startsWith("Запрещающие знаки") && labels[5].text.startsWith("Перекрёстки");
            assert rows[7].visible && labels[7].text.contains("1 из 2");
            int before=r.app.settings().groups;
            rows[2].press();assert r.app.settings().groups==(before^4);
            rows[2].press();assert r.app.settings().groups==before;
            back();
        }finally{r.app.finishLoad();}
        r.loadInBackground(System.currentTimeMillis());
        for(int i=0;i<500 && r.app.database().count==0;i++)Thread.sleep(10);
        for(String line:vwcn.Log.lines)assert !line.contains("IllegalAccess") && !line.contains("section_error"):line;
        view.render();
        assert title.text.startsWith("Радар") && r.app.database().count>0;
        assert labels[2].text.startsWith("Дальность") && rows[5].visible && labels[5].text.startsWith("Базы");
        back();rows[2].press();view.render();back();
        assert title.text.equals("Touareg+") && labels[1].text.contains("Start/Stop");
        view.detach();assert !view.attached();
        r.app.close();
        System.out.println("PASS run 43 separate skin loader, early Radar, root Start/Stop, eight Radar and six HUD controls with independent switches");
    }
    public static void main(String[] args)throws Exception{new SkinTest().run();}
}
