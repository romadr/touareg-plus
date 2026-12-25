package vwcn;

/** One shared line for NavBAP and KOMO. The car elides overflowing text. */
final class HudText {
    private HudText(){}
    static final int MAX=12;

    // The target VM predates String.offsetByCodePoints. Never split a UTF-16 pair.
    private static int end(String s,int count){
        int i=0;
        while(i<s.length() && count-->0){
            char c=s.charAt(i++);
            if(c>=0xd800 && c<=0xdbff && i<s.length() && s.charAt(i)>=0xdc00 && s.charAt(i)<=0xdfff)i++;
        }
        return i;
    }
    static String fit(String s){
        if(s.length()<=MAX)return s;
        int n=end(s,MAX);
        return n==s.length()?s:s.substring(0,n).trim();
    }

    // Reserve the entire posted speed, even when no matching image exists.
    static String speed(String label,int limit){
        String suffix=" "+limit;
        int room=MAX-suffix.length();
        if(label.length()>room){
            if(label.equals("Стоп+полосы"))label="Стоп+ряд";
            else if(label.equals("Стоп+размет."))label="Стоп+раз";
            else if(label.equals("Стоп-линия"))label="Стоп-лин";
            else if(label.equals("Ряды+размет."))label="Ряды+раз";
            else if(label.equals("Ср. скорость"))label="Ср. скор";
            else if(label.equals("Нач. участка"))label="Нач. уч.";
            else if(label.equals("Кон. участка"))label="Кон. уч.";
            else if(label.equals("Камера стоп"))label="Кам.стоп";
            else if(label.equals("Выделенка"))label="Выдел.";
            else if(label.equals("Остановка"))label="Остан.";
            else if(label.equals("Тест Камера"))label=room>=9?"Тест Кам.":"Тест К.";
            if(label.length()>room)label=label.substring(0,end(label,room)).trim();
        }
        return label+suffix;
    }
    // Keep the entire distance in the caption. The native distance is
    // reserved for navigation even with a single radar sign.
    static String alert(String label,int metres){
        int tenth=(metres+50)/100;
        String suffix=metres>=1000?" "+tenth/10+","+(tenth%10)+"км":" "+metres+" м";
        int room=MAX-suffix.length();
        if(label.length()>room){
            int space=label.lastIndexOf(' ');
            if(space>0 && space+1<label.length() && Character.isDigit(label.charAt(space+1))){
                String limit=label.substring(space);
                label=label.substring(0,end(label,room-limit.length()))+limit;
            }else{
                label=label.substring(0,end(label,room-1)).trim();
                if(!label.endsWith("."))label+=".";
            }
        }
        return label+suffix;
    }
    static String demo(String label){
        if(label.equals("Без обгона"))label="Не обг.";
        else if(label.equals("Съезд слева"))label="Съезд Л";
        else if(label.equals("Съезд справа"))label="Съезд П";
        else if(label.equals("Плав. вправо"))label="Направо";
        else if(label.equals("Разворот"))label="Развор.";
        else if(label.equals("Прибытие"))label="Финиш";
        return fit("Тест "+label);
    }

    // Road and description can both contain just a street name. Only strip
    // instruction text from a description, never from an explicit road.
    static String clean(String s){
        if(s==null || "null".equals(s))return "";
        StringBuffer out=null;
        boolean space=true;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(c<32)return "";
            boolean blank=c==' ' || c==0xa0 || c==0x202f;
            if(blank && (space || c!=' ') && out==null)out=new StringBuffer(s.substring(0,i));
            if(out!=null && !(blank && space))out.append(blank?' ':c);
            space=blank;
        }
        return (out==null?s:out.toString()).trim();
    }
    private static final String[] INSTRUCTIONS={
        "поверните ", "сверните ", "поворачивайте ", "продолжайте ", "держитесь ",
        "двигайтесь ", "съезжайте ", "развернитесь", "повернуть ", "налево ", "направо ",
        "плавно ", "резко ", "съезд с круга", "разворот на круге"
    };
    static String description(String s){
        for(int i=0;i<INSTRUCTIONS.length;i++){
            String prefix=INSTRUCTIONS[i];
            if(!s.regionMatches(true,0,prefix,0,prefix.length()))continue;
            String lower=s.toLowerCase();
            int at=lower.indexOf(" на ");
            if(at<0)at=lower.indexOf(" по ");
            return at<0 || lower.endsWith(" на круге")?"":s.substring(at+4);
        }
        return s;
    }

    // Type at either end, followed by the short form if there is room.
    private static final String[] TYPES={
        "улица","", "ул.","", "ул","", "улицу","", "улице","",
        "проспект","пр-т", "пр-т","пр-т", "пр.","пр.", "просп.","пр-т",
        "переулок","пер.", "пер.","пер.", "шоссе","ш.", "ш.","ш.",
        "проезд","пр-д", "пр-д","пр-д", "набережная","наб.", "наб.","наб.",
        "бульвар","б-р", "б-р","б-р", "площадь","пл.", "пл.","пл.",
        "тракт","тр.", "тупик","туп.", "туп.","туп."
    };
    static String road(String s){
        if(s.length()==0)return "";
        for(int i=0;i<TYPES.length;i+=2){
            String type=TYPES[i];
            int n=type.length(),pos=s.length()-n;
            if(pos<=0)continue;
            boolean first=s.regionMatches(true,0,type,0,n) &&
                (s.charAt(n)==' ' || type.endsWith("."));
            if(!first && !(s.charAt(pos-1)==' ' && s.regionMatches(true,pos,type,0,n)))continue;
            String body=(first?s.substring(n):s.substring(0,pos)).trim();
            String tag=TYPES[i+1];
            if(tag.length()>0 && body.length()+1+tag.length()<=MAX)
                return first?tag+" "+body:body+" "+tag;
            s=body;
            break;
        }
        if(s.regionMatches(true,0,"имени ",0,6))s=s.substring(6);
        else if(s.regionMatches(true,0,"им.",0,3))s=s.substring(3).trim();
        String project="проектируемый проезд ";
        if(s.regionMatches(true,0,project,0,project.length()))
            s="Пр-д "+s.substring(project.length());
        if(s.length()<=MAX)return s;

        // Keep numbered streets and highways intact. Use an initial for
        // two capitalized words only when it leaves the whole surname.
        int space=s.indexOf(' ');
        if(space>0){
            if(s.regionMatches(true,space," лет ",0,5))
                return fit(s.substring(0,space)+"л. "+s.substring(space+5));
            int last=s.lastIndexOf(' ');
            if(last+1<s.length() && Character.isDigit(s.charAt(last+1))){
                String number=s.substring(last);
                if(number.length()<MAX)return s.substring(0,end(s,MAX-number.length())).trim()+number;
            }
            if(space==last && s.indexOf('-')<0 && Character.isUpperCase(s.charAt(0)) && Character.isUpperCase(s.charAt(space+1))
                    && s.length()-space-1<=MAX-2){
                return s.charAt(0)+"."+s.substring(space+1);
            }
        }
        return fit(s);
    }
}
