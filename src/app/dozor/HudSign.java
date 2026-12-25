package dozor;

/** The primary forward alert owns the title, tile and distance together.
 * Tile keys correspond to src/video/hud/signs.inc, zero is a camera. */
final class HudSign {
    private HudSign(){}
    static int limit(Detector.Event e){
        if(e.kind==725)return e.voiceLimit;
        return Kinds.group(e.kind)==Kinds.CAMERAS?e.limit:0;
    }
    static int tile(int kind,int limit){
        if(limit==5 || limit>=10 && limit<=160 && limit%10==0)return limit;
        switch(kind){
            case 3:return 0;
            case 11:return 202;
            case 103:case 703:case 733:case 761:return 203;
            case 15:case 16:return 204;
            case 7:case 107:return 205;
            case 710:case 728:return 206;
            case 64:case 65:return 208;
            case 706:return 209;
            case 701:return 210;
            case 702:case 732:case 763:return 211;
            case 756:return 212;
            case 734:return 213;
            case 2:return 214;
            case 17:case 171:case 172:return 215;
            case 18:return 216;
            case 61:return 217;
            case 735:case 762:return 218;
            case 723:case 724:case 727:return 219;
            case 720:return 220;
            case 62:case 721:case 737:case 738:case 739:case 740:case 741:return 221;
            case 748:return 222;
            case 749:return 223;
            case 750:return 224;
            case 757:return 225;
            case 744:return 226;
            case 745:return 227;
            case 751:return 228;
            case 704:return 229;
            case 705:return 230;
            case 711:return 231;
            case 758:return 232;
            case 755:return 233;
            case 759:case 760:return 234;
            default:return Kinds.group(kind)==Kinds.CAMERAS || kind==108?0:207;
        }
    }
    private static boolean junction(int kind){
        return kind==730 || kind==731 || kind==734 || kind==736;
    }
    static String title(Detector.Event e){
        if(e.kind==3)return Junction.label(e);
        Detector.Event other=e.next;
        // Name the neighbouring junction before the camera has been passed.
        // The primary object still owns the picture, speed and distance.
        if(other!=null && !other.rear && other.distance>0 && Math.abs(e.distance-other.distance)<=60){
            if(Kinds.group(e.kind)==Kinds.CAMERAS && junction(other.kind))
                return "Кам.+перекр.";
            if(junction(e.kind) && Kinds.group(other.kind)==Kinds.CAMERAS)return "Перекр.+кам.";
        }
        return title(e.kind);
    }
    static String title(int kind){
        switch(kind){
            case 1:case 10:case 106:return "Камера";
            case 3:return "Камера";
            case 4:case 43:return "Ср. скорость";
            case 41:return "Нач. участка";
            case 42:return "Кон. участка";
            case 11:return "Выделенка";
            case 12:return "Обочина";
            case 13:return "Разметка";
            case 14:return "Тоннель";
            case 15:return "Наблюдение";
            case 18:return "Остановка";
            case 103:return "Камера стоп";
            case 107:case 7:return "Переход";
            case 108:return "Авиаконтроль";
            case 725:return "Лимит";
            case 726:return "Полосы";
            case 727:return "Оплата";
            case 728:return "Обгон";
            case 2:return "Пост ДПС";
            case 61:return "Работы";
            case 63:return "Авария";
            case 62:case 64:return "Неровность";
            case 65:return "Неровности";
            case 171:return "Весы";
            case 172:return "Платон";
            case 702:return "Уступите";
            case 703:return "Стоп";
            case 704:return "Въезд";
            case 705:return "Выезд";
            case 706:case 720:return "Переезд";
            case 710:return "Без обгона";
            case 711:return "Конец запр.";
            case 721:return "Шумовые";
            case 723:case 724:return "Оплата";
            case 730:case 731:case 734:case 736:return "Перекрёсток";
            case 732:case 763:return "Уступите";
            case 733:return "Стоп";
            case 735:return "Круг";
            case 739:return "Волны";
            case 741:return "Грунт";
            case 742:return "Опасность";
            case 743:return "Обзор";
            case 745:return "Животные";
            case 747:return "Опасный мост";
            case 748:return "Сужение";
            case 749:return "Суж. слева";
            case 750:return "Суж. справа";
            case 751:return "Трамвай";
            case 752:return "Подъём";
            case 753:return "Спуск";
            case 754:return "Развязка";
            case 755:return "Реверс";
            case 756:return "Нет въезда";
            case 757:return "Встречные";
            case 758:return "Односторон.";
            case 759:case 760:return "Пешеходы";
            case 761:return "Стоп у ж/д";
            case 762:return "Уступи кругу";
            default:return AlertLimits.label(kind);
        }
    }
}
