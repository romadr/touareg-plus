package vwcn;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

/** OEM status objects remain usable when the user returns to the radio. */
public final class CarPlayAudioTest {
    public static final class Pool {
        int audio = 6, phone = 2;
        public int getInteger(int property, int fallback) {
            return property == 1470 ? audio : property == 2910062 ? phone : fallback;
        }
    }
    public static final class Text {
        String content = "";
        public void setContent(String value) { content = value; }
        public void setEmptyString() { content = ""; }
    }
    public static final class Station {
        public Text primaryInformation = new Text(), secondaryInformation = new Text(),
            tertiaryInformation = new Text(), quaternaryInformation = new Text();
        public int pi_Type, si_Type, ti_Type, qi_Type;
    }
    public static final class Track {
        public String title = "Трек", artist = "Автор", album = "Альбом";
        public long duration = 200500L;
    }
    public static final class PlayPosition {
        public int timePosition = 12, totalPlayTime = 90;
    }
    public interface StageContext {}
    public static final class Stage {
        StageContext context = new StageContext() {};
        public void setDelegate(StageContext delegate) { context = delegate; }
    }
    public static final class Dispatcher {
        final Stage stage = new Stage();
        int refreshes;
        public Dispatcher getLogicalControlUnit(int id) { assert id == 49; return this; }
        public Dispatcher getContextDataPool() { return this; }
        public Stage getStage(int id) { assert id == 52; return stage; }
        public void processDatapoolChangeWithThreadChange(int group, int item, int value) {
            assert group == 49 && item == 52 && value == -1;
            refreshes++;
        }
    }
    public interface Media {
        void updateNowPlayingData(Track track, int validity);
        void updatePlayposition(long milliseconds, int validity);
        void updatePlayPosition(long milliseconds, int validity);
        void updateCoverArtUrl(Cover locator, int validity);
    }
    public static final class Cover {
        public String url;
        public Cover(String url) { this.url = url; }
    }
    public static final class Source {
        public int sourceType = 37, sourceState = 9;
    }
    public static final class Handle {
        public int fsgHandle = 65535, otherHandle = 11;
    }
    public static final class PictureService {
        final Stage source = new Stage(), handle = new Stage();
        final ArrayList<Integer> events = new ArrayList<>();
        long id;
        int sourceType, kind;
        Cover cover;
        public PictureService getLogicalControlUnit(int group) { assert group == 49; return this; }
        public PictureService getContextDataPool() { return this; }
        public Stage getStage(int item) { assert item == 16 || item == 22; return item == 16 ? source : handle; }
        public void processDatapoolChangeWithThreadChange(int group, int item, int value) {
            assert group == 49 && value == -1;
            events.add(item);
        }
        public void responseCoverArt(long id, int address, int sourceType, int kind, Cover cover) {
            assert address == 0;
            this.id = id; this.sourceType = sourceType; this.kind = kind; this.cover = cover;
            events.add(kind);
        }
    }
    private static void pictures(CarPlayAudio audio, Pool pool, Method cover, Method outgoing, Path file)
            throws Exception {
        var pictures = new PictureService();
        field("dispatcher").set(audio, pictures);
        field("refresh").set(audio, PictureService.class.getMethod(
            "processDatapoolChangeWithThreadChange", int.class, int.class, int.class));
        field("pictureService").set(audio, pictures);
        field("sendPicture").set(audio, PictureService.class.getMethod(
            "responseCoverArt", long.class, int.class, int.class, int.class, Cover.class));
        field("locator").set(audio, Cover.class.getConstructor(String.class));
        Method update = CarPlayAudio.class.getDeclaredMethod("updatePicture", field("track").getType());
        update.setAccessible(true);
        update.invoke(audio, field("track").get(audio));
        assert pictures.events.equals(java.util.List.of(16, 22, 1));
        assert pictures.sourceType == 15 && pictures.id > 0 && pictures.cover.url.equals(file.toString());
        Object[] originalSource = {new Source()}, originalHandle = {new Handle()};
        Source source = (Source) ((Object[]) outgoing.invoke(audio, 16, "statusProperty", originalSource))[0];
        Handle handle = (Handle) ((Object[]) outgoing.invoke(audio, 22, "statusProperty", originalHandle))[0];
        assert source.sourceType == pictures.sourceType && source.sourceState == 9;
        assert handle.fsgHandle == pictures.id && handle.otherHandle == 11;
        assert ((Source) originalSource[0]).sourceType == 37;
        assert ((Handle) originalHandle[0]).fsgHandle == 65535;

        var replace = CarPlayAudio.class.getDeclaredMethod("replacePictureReply", Object[].class,
            field("currentPicture").getType());
        replace.setAccessible(true);
        Object picture = field("currentPicture").get(audio);
        Object[] clear = {-1L, 0, 0, 0, null};
        assert (boolean) replace.invoke(null, clear, picture);
        assert clear[0].equals(pictures.id) && clear[2].equals(15) && clear[3].equals(1) && clear[4] == pictures.cover;
        assert (boolean) replace.invoke(null, new Object[]{pictures.id, 0, 15, 2, null}, picture);
        assert !(boolean) replace.invoke(null, new Object[]{pictures.id + 1, 0, 15, 2, null}, picture);
        assert !(boolean) replace.invoke(null, new Object[]{pictures.id, 1, 15, 2, null}, picture);
        assert !(boolean) replace.invoke(null, new Object[]{pictures.id, 0, 15, 1, pictures.cover}, picture);

        pictures.events.clear();
        update.invoke(audio, field("track").get(audio));
        assert pictures.events.isEmpty();
        long first = pictures.id;
        audio.invoke(null, cover, new Object[]{new Cover(file.toUri().toString()), 1});
        update.invoke(audio, field("track").get(audio));
        assert pictures.id != first && pictures.events.equals(java.util.List.of(22, 1));
        pictures.events.clear();
        pool.audio = 1;
        assert outgoing.invoke(audio, 16, "statusProperty", originalSource) == originalSource;
        assert outgoing.invoke(audio, 22, "statusProperty", originalHandle) == originalHandle;
        pool.audio = 6;
        audio.invoke(null, cover, new Object[]{null, 0});
        update.invoke(audio, field("track").get(audio));
        assert pictures.events.equals(java.util.List.of(0, 16, 22));
        assert pictures.id == -1 && pictures.sourceType == 0 && pictures.cover == null;
        assert outgoing.invoke(audio, 16, "statusProperty", originalSource) == originalSource;
    }
    private static Field field(String name) throws Exception {
        Field field = CarPlayAudio.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    private static void progress(CarPlayAudio audio, Pool pool, Method media, Method outgoing) throws Exception {
        var dispatcher = new Dispatcher();
        field("dispatcher").set(audio, dispatcher);
        field("refresh").set(audio, Dispatcher.class.getMethod(
            "processDatapoolChangeWithThreadChange", int.class, int.class, int.class));
        Method update = CarPlayAudio.class.getDeclaredMethod("updateProgress",
            field("track").getType(), long.class);
        update.setAccessible(true);
        Method position = Media.class.getMethod("updatePlayposition", long.class, int.class);
        Method alternate = Media.class.getMethod("updatePlayPosition", long.class, int.class);
        Object[] original = {new PlayPosition()};

        update.invoke(audio, field("track").get(audio), 30000L);
        assert dispatcher.refreshes == 1;
        audio.invoke(null, position, new Object[]{40250L, 1});
        update.invoke(audio, field("track").get(audio), 31000L);
        assert dispatcher.refreshes == 2;
        PlayPosition shown = (PlayPosition) ((Object[]) outgoing.invoke(audio, 52, "statusProperty", original))[0];
        assert shown.timePosition == 40 && shown.totalPlayTime == 200;
        assert ((PlayPosition) original[0]).timePosition == 12;

        audio.invoke(null, position, new Object[]{40999L, 1});
        update.invoke(audio, field("track").get(audio), 32000L);
        assert dispatcher.refreshes == 2;
        audio.invoke(null, alternate, new Object[]{12000L, 1});
        update.invoke(audio, field("track").get(audio), 33000L);
        assert dispatcher.refreshes == 3 : "backward seek refreshes the display";
        shown = (PlayPosition) ((Object[]) outgoing.invoke(audio, 52, "statusProperty", original))[0];
        assert shown.timePosition == 12 && shown.totalPlayTime == 200;
        audio.invoke(null, media, new Object[]{new Track(), 1});
        update.invoke(audio, field("track").get(audio), 34000L);
        assert dispatcher.refreshes == 3 : "duplicate metadata preserves the current position";

        audio.invoke(null, position, new Object[]{Long.MAX_VALUE, 1});
        shown = (PlayPosition) ((Object[]) outgoing.invoke(audio, 52, "statusProperty", original))[0];
        assert shown.timePosition == shown.totalPlayTime;
        var next = new Track();
        next.title = "Следующий";
        next.duration = 90000L;
        audio.invoke(null, media, new Object[]{next, 1});
        shown = (PlayPosition) ((Object[]) outgoing.invoke(audio, 52, "statusProperty", original))[0];
        assert shown.timePosition == 0 && shown.totalPlayTime == 90;
        pool.audio = 1;
        assert outgoing.invoke(audio, 52, "statusProperty", original) == original;
        pool.audio = 6;

        audio.invoke(null, position, new Object[]{0L, 0});
        update.invoke(audio, field("track").get(audio), 35000L);
        assert dispatcher.refreshes == 4 : "invalid position leaves the previous value cleared";
        assert outgoing.invoke(audio, 52, "statusProperty", original) == original;
        next.duration = 0L;
        audio.invoke(null, media, new Object[]{next, 1});
        audio.invoke(null, position, new Object[]{6000L, 1});
        assert outgoing.invoke(audio, 52, "statusProperty", original) == original;
    }
    public static void main(String[] args) throws Exception {
        var audio = (CarPlayAudio) field("INSTANCE").get(null);
        var pool = new Pool();
        field("active").setBoolean(audio, true);
        field("pool").set(audio, pool);
        field("readPool").set(audio, Pool.class.getMethod("getInteger", int.class, int.class));

        Method media = Media.class.getMethod("updateNowPlayingData", Track.class, int.class);
        Method outgoing = CarPlayAudio.class.getDeclaredMethod("outgoing", int.class, String.class, Object[].class);
        outgoing.setAccessible(true);
        audio.invoke(null, media, new Object[]{new Track(), 1});
        var oem = new Station();
        oem.primaryInformation.content = "FM";
        Object[] original = {oem};
        Object[] displayed = (Object[]) outgoing.invoke(audio, 21, "statusProperty", original);
        Station carplay = (Station) displayed[0];
        assert carplay != oem && original[0] == oem;
        assert "FM".equals(oem.primaryInformation.content);
        assert "Трек".equals(carplay.primaryInformation.content) && carplay.pi_Type == 72;
        assert "Автор".equals(carplay.secondaryInformation.content) && carplay.si_Type == 73;
        assert "Альбом".equals(carplay.tertiaryInformation.content) && carplay.ti_Type == 74;
        progress(audio, pool, media, outgoing);
        pool.audio = 1;
        assert outgoing.invoke(audio, 21, "statusProperty", original) == original;
        pool.audio = 6;
        pool.phone = 1;
        assert outgoing.invoke(audio, 21, "statusProperty", original) == original;
        pool.phone = 2;
        audio.invoke(null, media, new Object[]{new Track(), 0});
        assert outgoing.invoke(audio, 21, "statusProperty", original) == original;

        String clipped = CarPlayAudio.clipText("я".repeat(35) + "🎧" + "x");
        assert clipped.equals("я".repeat(35));
        assert clipped.getBytes(StandardCharsets.UTF_8).length <= 73;
        Path art = Path.of("cover art").toAbsolutePath();
        Files.write(art, new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10});
        assert CarPlayAudio.localCover(art.toUri().toString()).equals(art.toFile().getCanonicalFile());
        assert CarPlayAudio.localCover("file://" + art).equals(art.toFile().getCanonicalFile());
        assert CarPlayAudio.imageHeader(art.toFile());
        assert CarPlayAudio.localCover("https://example.test/cover.png") == null;
        assert CarPlayAudio.localCover("file://remote/cover.png") == null;
        Method cover = Media.class.getMethod("updateCoverArtUrl", Cover.class, int.class);
        audio.invoke(null, media, new Object[]{new Track(), 1});
        audio.invoke(null, cover, new Object[]{new Cover(art.toUri().toString()), 1});
        Track newTrack = new Track();
        newTrack.album = "Другой альбом";
        audio.invoke(null, media, new Object[]{newTrack, 1});
        Object current = field("track").get(audio);
        Field artPath = current.getClass().getDeclaredField("art");
        artPath.setAccessible(true);
        assert artPath.get(current).equals(art.toUri().toString());
        pictures(audio, pool, cover, outgoing, art.toFile().getCanonicalFile().toPath());
        assert artPath.get(field("track").get(audio)).equals("");
        Files.write(art, new byte[8]);
        assert !CarPlayAudio.imageHeader(art.toFile());
        Files.delete(art);
        System.out.println("PASS CarPlay metadata, playback progress, seek, OEM radio fallback and cover exchange");
    }
}
