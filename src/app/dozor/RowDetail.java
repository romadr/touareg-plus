package dozor;

import java.lang.reflect.Method;
import de.vw.mib.graphics.image.Image;
import de.vw.mib.widgets.models.*;

/** Extra passive children of the existing button. Its list controller keeps
 * sole ownership of the gesture, including cancellation during a swipe. */
public final class RowDetail {
    private final WidgetModel value,check;
    private final Image[] states;
    private static final Boolean YES=Boolean.TRUE,NO=Boolean.FALSE;
    private static Integer n(int v){return new Integer(v);}
    private static Object property(Object w,String key) throws Exception {
        return w.getClass().getMethod("get_"+key,new Class[0]).invoke(w,new Object[0]);
    }
    // The generated skin calls the 40/24 argument P2869 initializers.
    // Use the same label typography and get a private UI for each new child.
    private static WidgetModel make(WidgetModel from,Object[] args) throws Exception {
        Class impl=from.getClass();
        WidgetModel child=(WidgetModel)impl.newInstance();
        Class ui=Class.forName("de.vw.mib.widgets.ui.WidgetUI");
        Object old=impl.getMethod("getUI",new Class[0]).invoke(from,new Object[0]);
        Object fresh=old.getClass().newInstance();
        impl.getMethod("setUI",new Class[]{ui}).invoke(child,new Object[]{fresh});
        Method[] all=impl.getMethods();
        for(int i=0;i<all.length;i++){
            Method m=all[i];
            if(m.getName().equals("init") && m.getParameterTypes().length==args.length){
                m.invoke(child,args);
                return child;
            }
        }
        throw new NoSuchMethodException("widget init");
    }
    public RowDetail(WidgetModel[] w,Image[] images) throws Exception {
        ContainerModel button=(ContainerModel)w[1];
        WidgetModel bg=w[2],label=w[3];
        if(!(label instanceof AbstractTextModel) || !"TextLabel".equals(label.get_name()))
            throw new IllegalStateException("row");
        value=make(label,new Object[]{
            YES,n(2),property(label,"alignmentVertical"),n(255),YES,property(label,"baselineOffset"),
            n(0),n(0),property(label,"colorBackground"),property(label,"colorForeground"),
            property(label,"colorLowerBevel"),property(label,"colorsHighlightBackground"),
            property(label,"colorsHighlightForeground"),property(label,"colorUpperBevel"),n(0),n(0),
            property(label,"easing"),YES,property(label,"font"),property(label,"fontStyles"),
            property(label,"glowColor"),n(0),NO,n(label.get_height()),NO,property(label,"lineBreakMode"),
            property(label,"lineSpacing"),"DozorValue",property(label,"padding"),NO,NO,n(0),"",NO,
            property(label,"touchInsets"),NO,n(0),n(362),n(618),n(label.get_y())});
        WidgetModel icon=null;
        if(images!=null && images.length>8 && images[6]!=null && images[8]!=null && images[6]!=images[8]){
            try {
                icon=make(bg,new Object[]{YES,n(255),YES,property(bg,"blendColor"),n(0),property(bg,"color"),
                    NO,property(bg,"easing"),YES,property(bg,"glowColor"),n(0),NO,property(bg,"gradient"),
                    property(bg,"gradientColors"),n(52),images[6],NO,"DozorCheck",n(0),
                    property(bg,"touchInsets"),NO,n(52),n(928),n(21)});
            } catch(Exception unsupported){if(dozor.Diagnostics.active())Resident.report("check=plain type="+unsupported.getClass().getName());}
        }
        check=icon;states=images;
        WidgetModel[] old=button.getChildren();
        WidgetModel[] expanded=new WidgetModel[old.length+(icon==null?1:2)];
        System.arraycopy(old,0,expanded,0,old.length);
        expanded[old.length]=value;
        if(icon!=null)expanded[old.length+1]=icon;
        button.setChildren(expanded);
    }
    public boolean hasCheck(){return check!=null;}
    public void show(String text,boolean binary,boolean on,boolean enabled,boolean wide){
        boolean tick=binary && check!=null;
        value.set_enabled(enabled);
        if(check!=null){
            check.set_enabled(enabled);
            if(tick)((StaticImageModel)check).set_image(states[on?8:6]);
            check.set_visible(tick);
        }
        int edge=tick?908:980, x=wide?430:618;
        if(value.get_x()!=x)value.set_x(x);
        if(value.get_width()!=edge-x)value.set_width(edge-x);
        ((AbstractTextModel)value).set_text(text);
        value.set_visible(text.length()>0);
    }
    public static void top(WidgetModel list){
        try {
            list.getClass().getMethod("setViewportPosition",new Class[]{Integer.TYPE,Integer.TYPE})
                .invoke(list,new Object[]{n(0),n(0)});
        } catch(Exception e){if(dozor.Diagnostics.active())Resident.report("scroll=unchanged type="+e.getClass().getName());}
    }
}
