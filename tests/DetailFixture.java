package dozor;

import de.vw.mib.widgets.models.*;
import de.vw.mib.widgets.controller.WidgetController;
import de.vw.mib.widgets.ui.WidgetUI;
import de.vw.mib.graphics.image.Image;

/** The runtime harness expands the three comments into P2869 property getters
 * and the two different initializer parameter lists. */
public class DetailFixture implements AbstractTextModel,StaticImageModel,WidgetModel {
    public static class Ui implements WidgetUI {}
    public WidgetUI getUI(){return new Ui();}
    public void setUI(WidgetUI ui){assert ui instanceof Ui;}
    public String name="TextLabel",text;
    int width,x=30;
    boolean visible,enabled;
    Image image;
    public String get_name(){return name;}
    public int get_width(){return width;}
    public int get_height(){return 47;}
    public int get_x(){return x;}
    public int get_y(){return 23;}
    public boolean is_visible(){return visible;}
    public boolean is_activated(){return true;}
    public boolean areParentsVisible(){return true;}
    public void set_visible(boolean b){visible=b;}
    public void set_enabled(boolean b){enabled=b;}
    public void set_text(String s){text=s;}
    public void set_width(int w){width=w;}
    public void set_x(int x){this.x=x;}
    public void set_y(int y){}
    public void set_image(Image im){image=im;}
    public void invalidate(){}
    public WidgetController getController(){return null;}
    /* getters */
    public void init(/* text init */){
        assert (int)p2==2 && p28.equals("DozorValue") && !(boolean)p36 && (int)p37==0;
        assert (int)p38==362 && (int)p39==618 && (int)p40==23;
        name=(String)p28;width=(int)p38;x=(int)p39;
    }
    public void init(/* image init */){
        assert p18.equals("DozorCheck") && (int)p22==52 && (int)p23==928 && (int)p24==21;
        name=(String)p18;
    }
}
