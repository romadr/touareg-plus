package vwcn;

/** Check the packaged caption path with synthetic CarPlay data only. */
public final class HudTextTest {
    static PhoneTurn turn(int type,String road,String description){
        return PhoneTurn.parse("@cluster_cp\nsession_active:b:true\nroute_state:n:1\nsource_supports_rg:n:1\n"+
            "dist_to_maneuver:n:460\ncurrent_slot:n:0\nslot_count:n:1\nslot_0_iap_idx:n:0\n"+
            "slot_0_type:n:"+type+"\nslot_0_road:s:"+road+"\nslot_0_description:s:"+description+"\n");
    }
    static void check(String text){
        assert !text.isEmpty() && text.codePointCount(0,text.length())<=12:text;
        assert text.equals(text.trim()) && !text.contains("  ") && !text.contains("…") && !text.contains("..."):text;
    }
    static void expect(String value,String expected){
        check(value);
        assert value.equals(expected):value+" vs "+expected;
    }
    public static void main(String[] args){
        for(int t=1;t<=53;t++){
            PhoneTurn turn=turn(t,"","");
            assert turn!=null && turn.metres==460;
            expect(turn.caption,turn.direction);
            if(t>=28 && t<=46)expect(turn.direction,"Съезд "+(t-27));
        }
        expect(turn(1,"Тестовая улица","Другая").caption,"Тестовая");
        expect(turn(1,"","Берёзовый пер.").caption,"Берёзовый");
        expect(turn(1,"null","Поверните налево на улицу Ленина").caption,"Ленина");
        expect(turn(1,"  ","Поверните налево").caption,"Налево");
        expect(turn(1,"пер.\u00a0Мира","").caption,"пер. Мира");
        expect(turn(1,"  УЛ.   8  Марта  ","").caption,"8 Марта");
        expect(turn(1,"ул.\tМира","").caption,"Налево");
        expect(turn(1,"улица имени Юрия Гагарина","").caption,"Ю.Гагарина");
        expect(turn(1,"проспект Мира","").caption,"пр-т Мира");
        expect(turn(1,"улица 50 лет Октября","").caption,"50л. Октября");
        expect(turn(1,"М-12 Восток","").caption,"М-12 Восток");
        expect(turn(1,"Проектируемый проезд 1234","").caption,"Пр-д 1234");
        expect(turn(1,"Ленинградская 1234","").caption,"Ленингр 1234");
        expect(turn(50,"","Плавно направо").caption,"Плав. вправо");
        expect(turn(19,"","Разворот на круге").caption,"Разв. на кр.");
        expect(turn(1,"Абвгдежзийкл","").caption,"Абвгдежзийкл");
        expect(turn(1,"Абвгдежзийклм","").caption,"Абвгдежзийкл");
        expect(turn(1,"12345678901\ud83d\ude97А","").caption,"12345678901\ud83d\ude97");
        expect(turn(1,"Я".repeat(4096),"").caption,"Я".repeat(12));
        expect(HudText.speed("Светофор",120),"Светофор 120");
        expect(HudText.speed("Камера",95),"Камера 95");
        expect(HudText.distance(400),"400 м");
        expect(HudText.distance(999),"999 м");
        expect(HudText.distance(1000),"1,0 км");
        expect(HudText.distance(1250),"1,3 км");
        expect(HudText.distance(1999),"2,0 км");
        expect(HudText.speed("Ср. скорость",105),"Ср. скор 105");
        expect(HudText.speed("Нач. участка",110),"Нач. уч. 110");
        expect(HudText.speed("Кон. участка",110),"Кон. уч. 110");
        expect(HudText.speed(HudText.demo("Камера"),60),"Тест Кам. 60");
        for(String label:new String[]{"Камера","Ср. скорость","Нач. участка","Кон. участка","Лимит",
                "Камера стоп","Выделенка","Остановка","Светофор","Обочина","Разметка","Тоннель",
                "Переход","Полосы","Обгон","Тест Камера"}){
            for(int limit=1;limit<=200;limit++){
                String text=HudText.speed(label,limit);
                check(text);
                assert text.endsWith(" "+limit):text;
            }
        }
        for(int type:new int[]{1,23,50,30,22,3,4,12}){
            String text=HudText.demo(turn(type,"","").direction);
            check(text);
            assert text.startsWith("Тест "):text;
        }
        expect(HudText.demo(turn(30,"","").direction),"Тест Съезд 3");
        for(String label:new String[]{"Камера","Светофор","Без обгона","Работы","Стоп"})
            check(HudText.demo(label));
        System.out.println("PASS HUD titles up to 12 characters, 53 turns, both street fields, demos and exact speeds 1-200");
    }
}
