import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Fixed display 0 geometry. Build-time Java2D only, no fonts installed on the car. */
public final class InstallNotice {
    static final int W=1920,H=1020,C=W/2;
    static void center(Graphics2D g,int y,int size,boolean bold,String label,Color color){
        Font f=new Font("Arial",bold?Font.BOLD:Font.PLAIN,size);
        if(f.canDisplayUpTo(label)!=-1)throw new IllegalArgumentException(label);
        g.setFont(f);
        int width=g.getFontMetrics().stringWidth(label);
        if(width>1560)throw new IllegalArgumentException(label);
        g.setColor(color);
        g.drawString(label,C-width/2,y);
    }
    static void render(File folder,String name,String title,String hint)throws Exception{
        boolean done=name.equals("notice")||name.equals("restored")||name.equals("same");
        boolean error=name.equals("error");
        BufferedImage img=new BufferedImage(W,H,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        Color accent=new Color(error?0xffe6df:done?0x58e59b:0xffd237);
        Color dark=new Color(error?0x970e23:done?0x061612:0x181303);
        Color hair=new Color(error?0xce4854:done?0x325f50:0x655431);
        g.setPaint(new RadialGradientPaint(C,335,890,new float[]{0,.6f,1},
            new Color[]{new Color(error?0x9c152a:done?0x123e30:0x493711),new Color(error?0x640719:done?0x0a1c1d:0x1e1b14),new Color(error?0x380713:0x070d14)}));
        g.fillRect(0,0,W,H);
        center(g,147,55,true,"Touareg+",Color.WHITE);
        g.setColor(hair);
        g.setStroke(new BasicStroke(2));
        g.drawLine(350,361,790,361);g.drawLine(1130,361,1570,361);
        g.setColor(accent);
        g.fillOval(C-105,256,210,210);
        g.setColor(dark);
        g.setStroke(new BasicStroke(14,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        if(error){g.drawLine(C,300,C,366);g.fillOval(C-9,394,18,18);}
        else if(done){
            g.drawPolyline(new int[]{910,946,1011},new int[]{364,398,327},3);
        }else{
            g.drawLine(C,304,C,380);
            g.drawPolyline(new int[]{924,C,996},new int[]{344,380,344},3);
            g.drawLine(911,411,1009,411);
        }
        center(g,604,72,true,title,accent);
        center(g,696,44,false,hint,Color.WHITE);
        center(g,757,36,false,error?"До возврата в меню не выключайте питание и не вынимайте карту.":
            done?"Дождитесь завершения работы системы":
            "Сохраняйте питание. Не извлекайте носитель во время операции.",Color.WHITE);
        g.setColor(hair);g.setStroke(new BasicStroke(2));
        g.drawLine(360,818,1560,818);
        center(g,894,32,false,error?"Код ошибки в TouaregPlus-status.txt":"Этот мод распространяется бесплатно. Не платите за него.",error?accent:new Color(0xb7c1c9));
        g.dispose();
        File file=new File(folder,name+".jpg");
        if(!ImageIO.write(img,"jpeg",file))throw new IllegalStateException();
        BufferedImage saved=ImageIO.read(file);
        if(saved.getWidth()!=W || saved.getHeight()!=H)throw new IllegalStateException();
        Color mark=new Color(saved.getRGB(893,360));
        Color field=new Color(saved.getRGB(100,100));
        if(error?(field.getRed()<field.getGreen()+30 || field.getRed()<field.getBlue()+20):done?mark.getGreen()-mark.getRed()<95:mark.getRed()<225 || mark.getGreen()<180 || mark.getBlue()>110)
            throw new IllegalStateException("Wrong status colour");
    }
    public static void main(String[] args)throws Exception{
        File dest=new File(args[0]);
        render(dest,"modkit","MH2p SD ModKit загружен","Проверяем совместимость  ·  ModKit от LawPaul");
        render(dest,"package","Проверяем файлы","Touareg+  ·  1 из 5");
        render(dest,"prepare","Сохраняем исходные настройки","Touareg+  ·  2 из 5");
        render(dest,"carplay","Настраиваем CarPlay","Полноэкранный режим  ·  3 из 5");
        render(dest,"verify","Проверяем резервную копию","Touareg+  ·  4 из 5");
        render(dest,"apply","Устанавливаем Touareg+","Сохраняем данные и проверяем результат  ·  5 из 5");
        render(dest,"wireless","Беспроводной CarPlay","Завершаем настройку после перезапуска");
        render(dest,"checkwireless","Беспроводной CarPlay","Завершаем проверку Touareg+");
        render(dest,"recovery","Восстановление","Возвращаем сохранённые настройки магнитолы");
        render(dest,"notice","Готово","Touareg+ установлен. Дождитесь перезапуска.");
        render(dest,"same","Уже установлено","Эта версия Touareg+ уже установлена");
        render(dest,"restored","Восстановление завершено","Извлеките носитель и перезапустите магнитолу");
        render(dest,"error","Операция прервана","Окно закроется через 10 секунд.");
    }
}
