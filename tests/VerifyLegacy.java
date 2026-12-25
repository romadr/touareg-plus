// Request JVM verification without starting any VW service on the host.
public class VerifyLegacy {
    public static void main(String[] args) throws Exception {
        for(String name : args)
            Class.forName("vwcn."+name, false, VerifyLegacy.class.getClassLoader()).getDeclaredConstructors();
        System.out.println("PASS JVM verification of C11 adapters");
    }
}
