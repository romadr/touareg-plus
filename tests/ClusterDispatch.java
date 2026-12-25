package vwcn;

public final class ClusterDispatch {
    // Exercise the real packaged C11 command parser and display service dispatch.
    public static void main(String[] args){
        java.util.List<Integer> sent=new java.util.ArrayList<>();
        Rebind.bctx=new org.osgi.framework.BundleContext(){
            public org.osgi.framework.ServiceReference getServiceReference(String name){
                assert name.equals("de.vw.mib.display.DisplayManagementService");
                return new org.osgi.framework.ServiceReference(){};
            }
            public Object getService(org.osgi.framework.ServiceReference ref){
                return (de.vw.mib.display.DisplayManagementService)(display,ids)->{
                    assert display==4 && ids.length==1;
                    sent.add(ids[0]);
                };
            }
        };
        for(int i=0;i<2;i++){
            assert Rebind.rebind("hold58");
            assert java.util.Arrays.equals(Rebind.hold,new int[]{58});
            assert Rebind.rebind("unhold;33") && Rebind.hold==null;
        }
        assert sent.equals(java.util.Arrays.asList(58,33,58,33)):sent;
        Rebind.bctx=null;Rebind.holdSvc=null;
        System.out.println("PASS packaged C11 parser sends one layer to display 4 on both round trips");
    }
}
