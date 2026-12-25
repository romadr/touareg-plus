package dozor;

import java.io.*;
import java.nio.file.Files;

public class StreamTest {
    static void audio() throws Exception {
        File dir=new File(Resident.HOME,"pcm-v6");
        File ref=new File("ref.wav"),wav=new File("new.wav");
        String[] phrases={"alert.mp3 cam-type-1.mp3 na_60.mp3 distance-500.mp3",
            "alert.mp3 danil_rus/cam-type-1.mp3 danil_rus/na_60.mp3 danil_rus/distance-500.mp3","alert.mp3"};
        for(String phrase:phrases)for(int level=0;level<=100;level+=5) {
            Pcm.wav(ref,new Pcm(dir,phrase,level).data);
            WaveWriter.write(new Pcm.Layout(dir,phrase),level,wav);
            assert Files.mismatch(ref.toPath(),wav.toPath())==-1;
        }
        File clip=new File("short.pcm");
        Files.write(clip.toPath(),new byte[WaveWriter.BLOCK+2]);
        Pcm.Layout layout=new Pcm.Layout(new File("."),"short.mp3");
        Files.write(clip.toPath(),new byte[WaveWriter.BLOCK]);
        try {WaveWriter.write(layout,100,wav);throw new AssertionError();} catch(EOFException expected){}
        System.out.println("PASS streaming WAV 63 byte comparisons and truncated clip");
    }
    public static void main(String[] args) throws Exception {
        audio();
    }
}
