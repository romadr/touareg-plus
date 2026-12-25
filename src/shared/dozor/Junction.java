package dozor;

/** An RL camera retains its group and geometry. The message describes the
 * checks declared for this direction, independent of the posted road speed. */
final class Junction {
    private Junction(){}
    // TPR1 R1 trailer. A stop line is not a mandatory stop sign.
    static final int STOP_LINE=1, MARKINGS=2, LANES=4, CROSSING=8, PARKING=16, BUS=32;
    private static final String[] LABELS={"Камера","Стоп-линия","Разметка","Стоп+размет.",
        "Полосы","Стоп+полосы","Ряды+размет.","Стоп+полосы"};
    static String label(Detector.Event e){
        int mask=e.controls;
        if((mask&7)!=0)return LABELS[mask&7];
        if((mask&BUS)!=0)return "Выделенка";
        if((mask&CROSSING)!=0)return "Переход";
        if((mask&PARKING)!=0)return "Остановка";
        return e.limit>0?"Скорость":"Камера";
    }
    static int voice(int mask){
        int lines=mask&7;
        if(lines==MARKINGS)return 13;
        if(lines==LANES)return 726;
        if(lines!=0)return 800+lines;
        if((mask&BUS)!=0)return 11;
        if((mask&CROSSING)!=0)return 107;
        if((mask&PARKING)!=0)return 18;
        return 1;
    }
}
