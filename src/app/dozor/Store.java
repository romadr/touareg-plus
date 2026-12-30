package dozor;

import java.io.*;

/** Select a bundled provider. Online updates belong to Touareg+ only. */
final class Store {
    private final File folder,updates;
    private volatile CameraDB current = new CameraDB();

    Store(File folder){this(folder,new File(folder,"maps"));}
    Store(File folder,File updates){this.folder=folder;this.updates=updates;}
    CameraDB current() { return current; }
    // Publication and reset belong to CameraApp's monitor, never wait for a scan.
    void reset() { current=new CameraDB(); }
    void publish(CameraDB next) { current=next; }

    private static boolean valid(String name) {
        if(!(name.length()==28 || name.length()==31 && (name.endsWith("-r2.tpr") || CameraDB.fullExportName(name))) ||
                !name.startsWith("tp-") || name.charAt(15)!='-' ||
                !name.endsWith(".tpr"))return false;
        for(int i=3;i<24;i++)if(i!=15 && (name.charAt(i)<'0' || name.charAt(i)>'9'))return false;
        return true;
    }
    private static String version(File file){
        String name=file.getName();
        return name.length()==28?name.substring(0,24)+"-r1.tpr":name;
    }
    private static boolean alternateName(String name){
        return name.startsWith("hs-") && name.endsWith("-r2.tpr") && valid("tp-"+name.substring(3));
    }
    boolean hasAlternateMap(){return new File(folder,"ALT-MAP.READY").isFile();}
    static boolean isAlternateMap(CameraDB db){return db.file()!=null && alternateName(db.file().getName());}
    private static File[] maps(File dir,final boolean alternate){
        File[] files=dir.listFiles(new FilenameFilter(){
            public boolean accept(File parent,String name){return alternate?alternateName(name):valid(name);}
        });
        return files==null?new File[0]:files;
    }
    private File[] candidates(boolean alternate){
        File[] base=maps(folder,alternate), fresh=alternate?new File[0]:maps(updates,false);
        File[] list=new File[base.length+fresh.length];
        System.arraycopy(base,0,list,0,base.length);
        System.arraycopy(fresh,0,list,base.length,fresh.length);
        // Keep both paths for a repeated filename. The stable sort puts the
        // downloaded copy last, so a failed read still tries the bundled one.
        java.util.Arrays.sort(list,new java.util.Comparator(){
            public int compare(Object a,Object b){return version((File)a).compareTo(version((File)b));}
        });
        return list;
    }
    private CameraDB read(File f,CameraDB.Load load,boolean startup) throws IOException {
        boolean downloaded=f.getParentFile().equals(updates);
        if((downloaded || alternateName(f.getName())) && !new File(f+".idx").isFile())return null;
        CameraDB candidate=new CameraDB(f,load,startup);
        if((downloaded || !startup || alternateName(f.getName())) && !candidate.indexed)return null;
        String name=f.getName();
        return name.substring(3,11).equals(String.valueOf(candidate.date)) &&
               name.substring(16,24).equals(String.valueOf(candidate.build)) ? candidate : null;
    }
    CameraDB open(CameraDB.Load load) throws IOException {
        return open(load,false,false);
    }
    CameraDB open(CameraDB.Load load,boolean alternate,boolean verify) throws IOException {
        CameraDB db=find(load,null,alternate,verify);
        if(db==null)throw new IOException("Database unavailable");
        return db;
    }
    // With a minimum release only a fully checked, indexed release may skip download.
    CameraDB find(CameraDB.Load load,String minimum) throws IOException {
        return find(load,minimum,false,minimum!=null);
    }
    private CameraDB find(CameraDB.Load load,String minimum,boolean alternate,boolean verify) throws IOException {
        load.check();
        File[] list=candidates(alternate);
        for(int i=list.length-1;i>=0;i--){
            load.check();
            String name=list[i].getName();
            if(minimum!=null && (!CameraDB.updateName(name) || name.compareTo(minimum)<0))continue;
            try {
                CameraDB db=read(list[i],load,!verify);
                if(db!=null)return db;
            }catch(InterruptedIOException stopped){throw stopped;}
            catch(DataUpdate.Cancelled stopped){throw stopped;}
            catch(IOException damaged){if(Diagnostics.active())Resident.report("maps=invalid");}
        }
        return null;
    }
    CameraDB history(CameraDB.Load load,boolean verify) throws IOException {
        File file=new File(folder,"alt-map-history.tpr");
        if(!file.isFile())return null;
        CameraDB db=new CameraDB(file,load,!verify);
        if(!db.indexed)throw new IOException("Alternate map history index");
        return db;
    }
    static boolean owned(String name){
        return valid(name) && CameraDB.updateName(name) && name.substring(3,11).equals(name.substring(16,24));
    }
    // Housekeeping is confined to our download directory. Never remove the
    // embedded database or unknown files. Validate the fallback before pruning.
    void prune(File installed,DataUpdate.Guard guard) throws IOException {
        File[] files=updates.listFiles();
        if(files==null)return;
        CameraDB.Load load=new CameraDB.Load(guard);
        File previous=null;
        int others=0;
        for(int i=0;i<files.length;i++){
            File f=files[i];
            if(owned(f.getName()) && !f.equals(installed) && f.isFile())others++;
        }
        if(others>1){
            java.util.Arrays.sort(files);
            for(int i=files.length-1;i>=0;i--){
                File f=files[i];
                if(!owned(f.getName()) || f.getName().compareTo(installed.getName())>=0)continue;
                guard.check();
                try{
                    if(read(f,load,false)!=null){previous=f;break;}
                }catch(DataUpdate.Cancelled cancelled){throw cancelled;}
                catch(IOException damaged){/* skip broken candidates */}
            }
            if(previous==null)return;
        }
        for(int i=0;i<files.length;i++){
            File f=files[i];
            String n=f.getName();
            boolean index=n.endsWith(".idx");
            String name=index?n.substring(0,n.length()-4):n;
            if(!owned(name) || !f.isFile())continue;
            File data=index?new File(updates,name):f;
            if(data.equals(installed) || data.equals(previous))continue;
            if((previous!=null && name.compareTo(installed.getName())<0) || (index && !data.isFile())){
                guard.check();
                if(!f.delete() && Diagnostics.active())Resident.report("maps=cleanup_failed");
            }
        }
    }
}
