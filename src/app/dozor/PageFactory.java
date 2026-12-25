package dozor;

import java.io.*;
import java.lang.reflect.Constructor;

/** Nom lives in the selected skin's viewhandler.zip. Request it from the skin
 * service if it is invisible to C11. Only the two bundled UI classes belong to
 * this child loader. It never reads a class or a configuration from SD. */
final class PageFactory extends ClassLoader {
    private static final String TEMPLATE="generated.de.vw.mib.nav.view.internal.Nom";
    private static final String PAGE="dozor.CameraPage";
    private final Class skin;
    private PageFactory(Class template){super(PageFactory.class.getClassLoader());skin=template;}
    static Constructor resolve(Object factory) throws Exception {
        Class view;
        try {
            Class.forName(TEMPLATE);
            view=Class.forName(PAGE);
        } catch(ClassNotFoundException separate){
            if(dozor.Diagnostics.active())Resident.report("page=skin_loader");
            Object loader=Grid.field(factory,"skinClassLoader");
            Class service=Class.forName("de.vw.mib.skin.SkinClassLoader");
            Object template=service.getMethod("getViewHandler",new Class[]{String.class})
                .invoke(loader,new Object[]{TEMPLATE});
            if(template==null || !TEMPLATE.equals(template.getClass().getName()))throw new ClassNotFoundException(TEMPLATE);
            view=forSkin(template.getClass());
        }
        return view.getConstructor(new Class[]{Resident.class,Runnable.class});
    }
    static Class forSkin(Class template) throws Exception {
        return new PageFactory(template).loadClass(PAGE);
    }
    protected synchronized Class loadClass(String name,boolean resolve) throws ClassNotFoundException {
        if(TEMPLATE.equals(name))return skin;
        if(!PAGE.equals(name) && !(PAGE+"$Binding").equals(name))return super.loadClass(name,resolve);
        Class c=findLoadedClass(name);
        if(c==null) {
            InputStream in=PageFactory.class.getResourceAsStream("/"+name.replace('.','/')+".class");
            if(in==null)throw new ClassNotFoundException(name);
            try {
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] chunk=new byte[1024];
                int n;
                while((n=in.read(chunk))>0){
                    if(out.size()+n>32768)throw new IOException();
                    out.write(chunk,0,n);
                }
                byte[] code=out.toByteArray();
                c=defineClass(name,code,0,code.length);
            } catch(IOException bad){throw new ClassNotFoundException(name);}
            finally {try{in.close();}catch(IOException ignored){}}
        }
        if(resolve)resolveClass(c);
        return c;
    }
}
