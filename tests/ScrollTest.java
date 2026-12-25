package dozor;

import java.lang.reflect.*;
import de.vw.mib.view.internal.CloneData;
import de.vw.mib.graphics.image.*;
import de.vw.mib.widgets.models.*;
import generated.de.vw.mib.nav.view.internal.Nom;

public class ScrollTest extends ColumnTest {
    public interface Viewport {void setViewportPosition(int x,int y);}
    class ListRow extends Button {
        WidgetModel[] kids=new WidgetModel[0];
        ListRow(String name){
            super(name);
            widget=(WidgetModel)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{ContainerModel.class,WidgetListModel.class,Viewport.class},this);
        }
        public Object invoke(Object o,Method m,Object[] a){
            if(m.getName().equals("getChildren"))return kids;
            if(m.getName().equals("setChildren")){kids=(WidgetModel[])a[0];return null;}
            if(m.getName().equals("setViewportPosition")){assert (int)a[0]==0 && (int)a[1]==0;return null;}
            return super.invoke(o,m,a);
        }
    }
    DetailFixture detail,check,label;
    Button lastCell,optionalCell;
    @Override void bind(){
        title=new Button("Title");back=new Button("Button_Close");
        ListRow list=new ListRow("WidgetList");list.width=1151;
        CloneData root=new CloneData();
        root.widgets=new WidgetModel[]{list.widget,null,null,title.widget,back.widget};
        Button[] cells=new Button[9];ListRow[] nested=new ListRow[9];
        Nom.icons=new Image[18];
        for(int i=0;i<18;i++)Nom.icons[i]=new Image(new ScaleImage());
        for(int i=0;i<9;i++){
            int slot=i>5?i-1:i;
            CloneData child=new CloneData();Button text=new Button("TextLabel");
            if(i!=5)rows[slot]=text;
            nested[i]=new ListRow("Button_Opt");cells[i]=new Button("ListItem_Opt");
            cells[i].visible=i!=5;
            child.widgets=new WidgetModel[]{cells[i].widget,nested[i].widget,new Button("Background").widget,text.widget};
            if(i==3){
                DetailFixture bg=new DetailFixture();bg.name="Background";
                label=new DetailFixture();
                child.widgets[2]=bg;child.widgets[3]=label;
                nested[i].kids=new WidgetModel[]{bg,label};
                page.initCloneData(child);
                assert nested[i].kids.length==4;
                detail=(DetailFixture)nested[i].kids[2];check=(DetailFixture)nested[i].kids[3];
            }
            page.simulated[11+i]=child;
        }
        page.simulate(root);page.registerOutEvents(root);page.registerOutEvents(root);
        assert list.orientation==0 && list.width==1151;
        assert title.text.equals("Touareg+");
        for(int i=0;i<9;i++){
            assert cells[i].visible==(i<4);
            if(i!=5)rows[i>5?i-1:i].listener=cells[i].listener;
        }
        assert rows[0].text.contains("Радар") && rows[1].text.contains("Start/Stop");
        assert cells[2].visible && rows[2].text.contains("Проекция HUD");
        assert cells[3].visible && label.text.equals("Расширенная диагностика");
        rows[7].press();assert title.text.equals("Touareg+");
        assert rows[1].text.endsWith("Откл. при старте");
        locked=true;rows[1].press();locked=false;
        assert rows[1].text.endsWith("Откл. при старте") && rows[2].text.contains("Проекция HUD");
        for(String mode:new String[]{"Не влиять","Откл. при старте"}){
            rows[1].press();
            assert rows[1].text.endsWith(mode) && !rows[1].text.contains(">");
            assert cells[1].enabled && nested[1].enabled && rows[1].enabled;
            assert rows[2].text.contains("Проекция HUD") && title.text.equals("Touareg+");
        }
        rows[2].press();assert title.text.equals("Проекция HUD");
        back();assert title.text.equals("Touareg+");
        rows[0].press();
        assert title.text.startsWith("Радар") && rows[0].text.contains("Предупреждения");
        rows[4].press();assert title.text.equals("Типы предупреждений");back();
        System.out.println("PASS Touareg+ hierarchy, locked controls, two modes and Radar");
        for(int i=0;i<9;i++){
            if(i==5){optionalCell=cells[i];assert !cells[i].visible && cells[i].listener!=null;continue;}
            if(i==8){lastCell=cells[i];assert !lastCell.visible;rows[7].listener=lastCell.listener;continue;}
            if(i==6)assert rows[5].text.contains("Обновить базу");
            if(i==7)assert rows[6].text.contains("Умная озвучка");
            assert nested[i].enabled && nested[i].visible && nested[i].width==1010;
            assert cells[i].width==1010 && cells[i].enabled && cells[i].listener!=null;
            rows[i>5?i-1:i].listener=cells[i].listener;
        }
        assert detail.visible && !check.visible && label.width==578 && label.text.equals("Сигнал при превышении");
        assert !lastCell.visible;
    }
}
