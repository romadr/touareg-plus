package dozor;

/** Internal alert and voice codes. Bits are persisted in settings. */
public final class Kinds {
    public static final int ALL=255, CAMERAS=1;
    private Kinds() {}
    static final String[] LABELS={"Камеры и участки","Муляжи и наблюдение","Дети и переходы",
        "Неровности","Опасности и переезды","Дорожные знаки","Посты и патрули","Грузовой контроль"};
    static int group(int type) {
        switch (type) {
            case 1: case 3: case 4: case 5: case 10: case 11: case 12: case 13: case 14:
            case 18: case 41: case 42: case 43: case 103: case 105: case 106: case 107: case 726: case 728: return CAMERAS;
            case 15: case 16: case 727: return 2;
            case 7: case 701: case 759: case 760: return 4;
            case 737: case 738: case 739: case 740: case 741:
            case 62: case 64: case 65: case 721: return 8;
            case 730: case 731: case 732: case 733: case 734: case 735: case 736:
            case 742: case 743: case 744: case 745: case 746: case 747: case 748: case 749:
            case 750: case 751: case 752: case 753: case 754: case 761: case 762: case 763:
            case 6: case 61: case 63: case 706: case 707: case 709: case 720: case 722: return 16;
            case 755: case 756: case 757: case 758:
            case 702: case 703: case 704: case 705: case 710: case 711: case 723: case 724: case 725: return 32;
            case 2: case 104: case 108: return 64;
            case 17: case 171: case 172: return 128;
            default: return 0;
        }
    }
    static boolean device(int kind) {
        return group(kind)==CAMERAS || group(kind)==2 || kind==2 || kind==17 || kind==171;
    }
    // One template per visual style. Zero has no HUD presentation.
    static int hudStyle(int kind) {
        if (kind==41 || kind==16 || kind==701) return kind;
        return group(kind)==CAMERAS?1:0;
    }
    /** Announce clearance for point controls and observation sites. Section
     * boundaries have dedicated speech. Keep truck-only checks separate. */
    static boolean passVoice(int kind) {
        if(kind==41 || kind==43)return false;
        int category=group(kind);
        return category==CAMERAS || category==2 || category==64 || (category==128 && kind!=171);
    }
}
