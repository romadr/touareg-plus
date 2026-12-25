package dozor;

import java.io.File;
final class Resident {
    static final File HOME=new File("not-an-infotainment-unit");
    static final void report(String text) {}
    static boolean menuAllowed(){return true;}
}
final class HudWatch {
    static final class Park {
        void open(){}
        boolean ready(){return true;}
        void refreshSpeed(){}
        void close(){}
    }
}
