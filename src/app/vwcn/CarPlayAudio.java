package vwcn;

import de.vw.mib.asl.framework.api.dsiproxy.DSIProxy;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URISyntaxException;
import org.dsi.ifc.base.DSIListener;

/** Publishes local CarPlay metadata through the P2869 instrument audio page. */
final class CarPlayAudio implements InvocationHandler {
    private static final String CARPLAY = "org.dsi.ifc.carplay.DSICarplay";
    private static final String PICTURES = "org.dsi.ifc.kombipictureserver.DSIKombiPictureServer";
    private static final int AUDIO_SD = 49, ACTIVE_SOURCE = 16, STATION_INFO = 21,
        STATION_HANDLE = 22, PLAY_POSITION = 52;
    private static final int TIME_LIMIT = 65534; // AudioSD uses 65535 for an unknown time.
    private static final int AUDIO_COMPONENT = 1470, PHONE_TYPE = 2910062;
    private static final int SMARTPHONE = 6, CARPLAY_TYPE = 2;
    private static final int BAP_ADDRESS = 0, PORTABLE_MEDIA = 15, CARPLAY_PICTURE = 37;
    private static final int NO_PICTURE = 0, NORMAL_PICTURE = 1, DEFAULT_PICTURE = 2;
    private static final Class[] NO_TYPES = new Class[0];
    private static final Object[] NO_ARGS = new Object[0];
    private static final File OFF = new File("/tmp/touareg_plus_audio_off");
    private static final File ART_OFF = new File("/tmp/touareg_plus_cover_off");
    private static final long MAX_ART = 2L * 1024L * 1024L;
    private static final Track EMPTY = new Track("", "", "", "", 0, -1, 0);
    private static final CarPlayAudio INSTANCE = new CarPlayAudio();

    private volatile Track track = EMPTY;
    private volatile Picture currentPicture, requestedPicture;
    private volatile boolean active;
    private long started, retry, progressRetry;
    private DSIProxy dsi;
    private Object media, pool, dispatcher, pictureService;
    private Class mediaListenerType;
    private DSIListener mediaListener, pictureListener;
    private Class pictureListenerType;
    private Class pictureInterceptorType;
    private Object pictureInterceptor;
    private Method notifyMedia, clearMedia, readPool, refresh, sendPicture;
    private Constructor locator;
    private int[] mediaAttributes;
    private Stage station, pictureSource, handle, progress;
    private Track displayed = EMPTY;
    private int displayedDuration, displayedPosition = -1;
    private int nextHandle, pictureErrors, coverRevision;
    private volatile boolean textError;
    private boolean pictureDisabled;
    private String pictureState = "";
    private int pictureSession;
    private String lastRequest = "", lastReply = "";

    private static final class Track {
        final String title, artist, album, art;
        final int duration, position, artRevision;
        Track(String title, String artist, String album, String art, int duration, int position, int artRevision) {
            this.title = title; this.artist = artist; this.album = album; this.art = art;
            this.duration = duration; this.position = position; this.artRevision = artRevision;
        }
        boolean hasProgress() {
            return duration > 0 && position >= 0;
        }
        boolean sameText(Track other) {
            return title.equals(other.title) && artist.equals(other.artist) && album.equals(other.album);
        }
    }

    private static final class Picture {
        final int handle, revision;
        final String path;
        final long size, changed;
        final Object locator;
        Picture(int handle, int revision, File file, Object locator) {
            this.handle = handle; this.revision = revision; path = file.getPath();
            size = file.length(); changed = file.lastModified(); this.locator = locator;
        }
        boolean matches(int revision, File file) {
            return this.revision == revision && path.equals(file.getPath()) &&
                size == file.length() && changed == file.lastModified();
        }
    }

    static void tick(long now) {
        try { INSTANCE.update(now); }
        catch (Exception problem) {
            INSTANCE.fail(now, problem);
        } catch (LinkageError problem) {
            INSTANCE.fail(now, problem);
        }
    }

    static void close() {
        try { INSTANCE.disconnect(); }
        catch (LinkageError problem) { INSTANCE.fail(System.currentTimeMillis(), problem); }
    }

    private void fail(long now, Throwable problem) {
        if (now < retry) return;
        retry = now + 5000L;
        Log.log("TP25 audio status=unavailable error=" + problem.getClass().getName());
    }

    private void update(long now) throws Exception {
        if (started == 0L || now < started) started = now;
        if (now - started < 25000L) return;
        if (OFF.exists()) {
            if (media != null) disconnect();
            return;
        }
        if (now < retry || (media == null && !connect())) return;
        boolean previouslyActive = active;
        active = isCarPlayAudio();
        if (read(PHONE_TYPE) != CARPLAY_TYPE) resetTrack();
        if (active && !previouslyActive && track.title.length() == 0) {
            notifyMedia.invoke(media, new Object[]{mediaAttributes, mediaListener});
        }
        Track next = active ? track : EMPTY;
        if (station == null || !station.installed()) {
            station = bind(STATION_INFO);
            if (station == null) {
                retry = now + 5000L;
                return;
            }
            displayed = EMPTY;
            Log.log("TP25 audio station=ready");
        }
        if (!next.sameText(displayed)) {
            refresh(STATION_INFO);
            displayed = next;
            Log.log("TP25 audio track=" + (next.title.length() > 0 ? "available" : "cleared"));
        }
        try {
            updateProgress(next, now);
        } catch (Exception problem) {
            progressFailure(now, problem);
        } catch (LinkageError problem) {
            progressFailure(now, problem);
        }
        try {
            updatePicture(next);
        } catch (Exception problem) {
            pictureFailure(problem);
        } catch (LinkageError problem) {
            pictureFailure(problem);
        }
    }

    private boolean connect() throws Exception {
        Class factoryType = Class.forName("de.vw.mib.bap.mqbab2.common.api.APIFactory");
        Object factory = factoryType.getMethod("getAPIFactory", NO_TYPES).invoke(null, NO_ARGS);
        if (factory == null) return false;
        Object dataPool = call(factory, "getDataPool");
        Class provider = Class.forName("de.vw.mib.asl.api.bap.BAPInterfaceProvider");
        Object bap = field(provider, "_bapDispatcher").get(null);
        if (bap == null) {
            try { bap = field(factoryType, "bapDispatcher").get(null); }
            catch (NoSuchFieldException ignored) {}
        }
        if (dataPool == null || bap == null) return false;
        Method getter = method(dataPool.getClass(), "getInteger", new Class[]{Integer.TYPE, Integer.TYPE});
        Method redraw = method(bap.getClass(), "processDatapoolChangeWithThreadChange",
            new Class[]{Integer.TYPE, Integer.TYPE, Integer.TYPE});
        DSIProxy proxy = DSIProxyFactory.getDSIProxyAPI().getDSIProxy();
        Class type = Class.forName(CARPLAY);
        Object service = proxy.getService(null, type);
        if (service == null) return false;
        Class events = Class.forName(CARPLAY + "Listener");
        DSIListener listener = (DSIListener) wrap(events, this);
        Class[] notification = {int[].class, DSIListener.class};
        Method subscribe = type.getMethod("setNotification", notification);
        Method unsubscribe = type.getMethod("clearNotification", notification);
        int[] baseAttrs = {type.getField("ATTR_NOWPLAYINGDATA").getInt(null),
                           type.getField("ATTR_COVERARTURL").getInt(null)};
        int[] attrs = baseAttrs;
        try {
            attrs = new int[]{baseAttrs[0], baseAttrs[1], type.getField("ATTR_PLAYPOSITION").getInt(null)};
        } catch (NoSuchFieldException ignored) {}
        proxy.addResponseListener(null, events, listener);
        try {
            try {
                subscribe.invoke(service, new Object[]{attrs, listener});
            } catch (InvocationTargetException failed) {
                if (attrs == baseAttrs) throw failed;
                try { unsubscribe.invoke(service, new Object[]{attrs, listener}); }
                catch (Exception ignored) {}
                attrs = baseAttrs;
                subscribe.invoke(service, new Object[]{attrs, listener});
                Log.log("TP25 audio progress=subscription_unavailable");
            }
        } catch (Exception failed) {
            proxy.removeResponseListener(null, events, listener);
            throw failed;
        }
        dsi = proxy; media = service; mediaListener = listener; mediaListenerType = events;
        notifyMedia = subscribe; clearMedia = unsubscribe; mediaAttributes = attrs;
        pool = dataPool; readPool = getter; dispatcher = bap; refresh = redraw;
        Log.log("TP25 audio media=subscribed");
        return true;
    }

    private int read(int property) throws Exception {
        return ((Number) readPool.invoke(pool, new Object[]{new Integer(property), new Integer(-1)})).intValue();
    }

    private boolean isCarPlayAudio() throws Exception {
        return read(AUDIO_COMPONENT) == SMARTPHONE && read(PHONE_TYPE) == CARPLAY_TYPE;
    }

    private synchronized void resetTrack() { track = EMPTY; }

    public synchronized Object invoke(Object proxy, Method method, Object[] args) throws Exception {
        String name = method.getName();
        if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, name, args);
        if (args == null || args.length != 2 || !(args[1] instanceof Number)) return null;
        Object value = ((Number) args[1]).intValue() == 1 ? args[0] : null;
        try {
            if ("updateNowPlayingData".equals(name)) {
                if (value == null) {
                    track = EMPTY;
                } else {
                    String title = text(value, "title"), artist = text(value, "artist"), album = text(value, "album");
                    int duration = duration(value);
                    boolean sameTrack = title.equals(track.title) && artist.equals(track.artist) &&
                        album.equals(track.album) && duration == track.duration;
                    int position = sameTrack ? track.position : duration > 0 ? 0 : -1;
                    // Cover URL is a separate DSI attribute and can arrive before the next title.
                    track = title.length() == 0 ? EMPTY :
                        new Track(title, artist, album, track.art, duration, position, track.artRevision);
                }
            } else if ("updateCoverArtUrl".equals(name)) {
                String path = value == null ? "" : stringField(value, "url");
                track = new Track(track.title, track.artist, track.album, path, track.duration, track.position,
                    ++coverRevision);
            } else if ("updatePlayposition".equals(name) || "updatePlayPosition".equals(name)) {
                long ms = value instanceof Number ? ((Number) value).longValue() : -1L;
                int position = ms < 0L ? -1 : (int) Math.min(track.duration, ms / 1000L);
                if (track.duration > 0 && position != track.position)
                    track = new Track(track.title, track.artist, track.album, track.art, track.duration, position,
                        track.artRevision);
            }
        } catch (Exception problem) {
            Log.log("TP25 audio metadata=invalid error=" + problem.getClass().getName());
        }
        return null;
    }

    private static int duration(Object value) {
        try {
            long ms = field(value.getClass(), "duration").getLong(value);
            if (ms > 0) return (int) Math.min(TIME_LIMIT, Math.max(1L, ms / 1000L));
        } catch (Exception ignored) {}
        return 0;
    }

    private void updateProgress(Track next, long now) throws Exception {
        if (now < progressRetry) return;
        if (progress == null || !progress.installed()) {
            if (!next.hasProgress()) return;
            progress = bind(PLAY_POSITION);
            if (progress == null) {
                progressRetry = now + 5000L;
                return;
            }
            displayedDuration = 0;
            displayedPosition = -1;
            Log.log("TP25 audio progress=ready");
        }
        int duration = next.hasProgress() ? next.duration : 0;
        int position = next.hasProgress() ? next.position : -1;
        if (duration == displayedDuration && position == displayedPosition) return;
        refresh(PLAY_POSITION);
        displayedDuration = duration;
        displayedPosition = position;
    }

    private void progressFailure(long now, Throwable problem) {
        progressRetry = now + 5000L;
        Log.log("TP25 audio progress=unavailable error=" + problem.getClass().getName());
    }

    private void updatePicture(Track next) throws Exception {
        if (next.title.length() == 0 || pictureDisabled || ART_OFF.exists()) {
            clearPicture();
            return;
        }
        if (next.art.length() == 0) {
            pictureStatus("no_url");
            clearPicture();
            return;
        }
        File file = localCover(next.art);
        if (file == null) {
            pictureStatus("file_unavailable");
            clearPicture();
            return;
        }
        if (pictureService == null && !connectPictures()) {
            pictureStatus("service_unavailable");
            return;
        }
        // The cluster's portable-media cover route keys the picture by source and handle.
        boolean bindSource = pictureSource == null || !pictureSource.installed();
        if (bindSource) pictureSource = bind(ACTIVE_SOURCE);
        boolean bindHandle = handle == null || !handle.installed();
        if (bindHandle) handle = bind(STATION_HANDLE);
        if (pictureSource == null || handle == null) {
            clearPicture();
            pictureStatus("bap_unavailable");
            return;
        }
        Picture shown = currentPicture;
        if (shown != null && shown.matches(next.artRevision, file)) {
            if (bindSource || bindHandle || requestedPicture == shown) {
                if (bindSource) refresh(ACTIVE_SOURCE);
                if (bindHandle) refresh(STATION_HANDLE);
                requestedPicture = null;
                send(shown);
            }
            return;
        }
        if (!imageHeader(file)) {
            pictureStatus("invalid_image");
            clearPicture();
            return;
        }
        nextHandle = nextHandle % 65534 + 1;
        Picture nextPicture = new Picture(nextHandle, next.artRevision, file,
            locator.newInstance(new Object[]{file.getPath()}));
        requestedPicture = null;
        currentPicture = nextPicture;
        if (shown == null || bindSource) refresh(ACTIVE_SOURCE);
        refresh(STATION_HANDLE);
        send(nextPicture);
        pictureStatus("published");
        Log.log("TP25 audio cover_push handle=" + nextPicture.handle + " source=" + PORTABLE_MEDIA +
            " bytes=" + nextPicture.size);
    }

    private void pictureStatus(String state) {
        if (!dozor.Diagnostics.active()) return;
        int session = dozor.Diagnostics.sessionNumber();
        if (session == pictureSession && state.equals(pictureState)) return;
        pictureSession = session; pictureState = state;
        Log.log("TP25 audio cover=" + state);
    }

    private boolean connectPictures() throws Exception {
        Class type = Class.forName(PICTURES);
        Object service = dsi.getService(null, type);
        if (service == null) return false;
        Class loc = Class.forName("org.dsi.ifc.global.ResourceLocator");
        Method send = type.getMethod("responseCoverArt",
            new Class[]{Long.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, loc});
        locator = loc.getConstructor(new Class[]{String.class});
        pictureListenerType = Class.forName(PICTURES + "Listener");
        pictureListener = (DSIListener) wrap(pictureListenerType, new InvocationHandler() {
            public Object invoke(Object proxy, Method method, Object[] args) {
                String name = method.getName();
                if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, name, args);
                if ("indicationCoverArt".equals(name) && pictureKey(args)) {
                    Picture p = currentPicture;
                    boolean matches = p != null && currentCarPlaySource() && pictureRequest(args, p);
                    if (matches) requestedPicture = p;
                    pictureExchange("cover_request", args[0], args[1], args[2], " match=" + matches);
                }
                return null;
            }
        });
        dsi.addResponseListener(null, pictureListenerType, pictureListener);
        pictureService = service; sendPicture = send;
        checkPictureSupport();
        observePictureReplies(type);
        return true;
    }

    private void checkPictureSupport() {
        try {
            Class factory = Class.forName("de.vw.mib.asl.framework.api.diagnosis.ASLDiagnosisFactory");
            Object api = call(factory.getMethod("getDiagnosisApi", NO_TYPES).invoke(null, NO_ARGS), "getAdaptionApi");
            Class response = Class.forName("de.vw.mib.asl.framework.api.diagnosis.AdaptionResponse");
            Object listener = wrap(response, new InvocationHandler() {
                public Object invoke(Object proxy, Method method, Object[] args) {
                    if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, method.getName(), args);
                    if ("onSuccess".equals(method.getName()) && args != null && args.length > 0 && args[0] != null) {
                        try {
                            Object config = args[0];
                            Method getter = method(config.getClass(), "getBoolean", new Class[]{Integer.TYPE});
                            Object enabled = getter.invoke(config, new Object[]{new Integer(1174)});
                            if (enabled instanceof Boolean) Log.log("TP25 audio cover_config=" + enabled);
                        } catch (Exception ignored) {}
                    }
                    return null;
                }
            });
            method(api.getClass(), "requestDashboardDisplayConfig", new Class[]{response})
                .invoke(api, new Object[]{listener});
        } catch (Exception ignored) {}
    }

    private void observePictureReplies(Class type) {
        try {
            Class hook = Class.forName("de.vw.mib.asl.framework.api.dsiproxy.DSIProxyInterceptor");
            Class utils = Class.forName("de.vw.mib.asl.framework.internal.framework.dsi.util.Utils");
            Object index;
            try {
                index = utils.getMethod("getTypeIndex", new Class[]{Class.class}).invoke(null, new Object[]{type});
            } catch (NoSuchMethodException absent) {
                index = utils.getMethod("getTypeIndex", new Class[]{String.class}).invoke(null, new Object[]{PICTURES});
            }
            final Object response = new Integer(type.getField("RT_RESPONSECOVERART").getInt(null));
            Object name = utils.getMethod("getRuntimeServiceMethodName", new Class[]{Integer.TYPE, Integer.TYPE})
                .invoke(null, new Object[]{index, response});
            if (!"responseCoverArt".equals(name)) {
                pictureStatus("interceptor_unavailable");
                return;
            }
            Object interceptor = wrap(hook, new InvocationHandler() {
                public Object invoke(Object proxy, Method method, Object[] args) {
                    if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, method.getName(), args);
                    if (!"before".equals(method.getName())) return null;
                    if (args != null && args.length >= 4 &&
                            response.equals(args[2]) && args[3] instanceof Object[]) {
                        Object[] reply = (Object[]) args[3];
                        if (reply.length == 5 && pictureKey(reply) && reply[3] instanceof Number) {
                            int kind = ((Number) reply[3]).intValue();
                            Object id = reply[0], address = reply[1], source = reply[2];
                            Picture p = currentPicture;
                            boolean replaced = p != null && currentCarPlaySource() && replacePictureReply(reply, p);
                            pictureExchange("cover_reply", id, address, source, " type=" + kind + " replaced=" + replaced);
                        }
                    }
                    return Boolean.TRUE;
                }
            });
            method(dsi.getClass(), "addServiceInterceptor", new Class[]{Class.class, hook})
                .invoke(dsi, new Object[]{type, interceptor});
            pictureInterceptorType = hook; pictureInterceptor = interceptor;
        } catch (Exception problem) {
            pictureStatus("interceptor_unavailable");
        }
    }

    private boolean currentCarPlaySource() {
        try { return active && isCarPlayAudio(); }
        catch (Exception ignored) { return false; }
    }

    private static boolean pictureKey(Object[] args) {
        return args != null && args.length >= 3 && args[0] instanceof Number &&
            args[1] instanceof Number && args[2] instanceof Number;
    }

    private static boolean pictureRequest(Object[] args, Picture p) {
        int source = ((Number) args[2]).intValue();
        return ((Number) args[0]).longValue() == p.handle && ((Number) args[1]).intValue() == BAP_ADDRESS &&
            (source == PORTABLE_MEDIA || source == CARPLAY_PICTURE);
    }

    private static boolean replacePictureReply(Object[] reply, Picture p) {
        int kind = ((Number) reply[3]).intValue();
        if (kind != NO_PICTURE && kind != DEFAULT_PICTURE) return false;
        long id = ((Number) reply[0]).longValue();
        int source = ((Number) reply[2]).intValue();
        // OEM can clear with a global, unkeyed reply while BAP is showing our cover.
        boolean globalClear = source == 0 && (id == -1L || id == 0L || id == 65535L);
        if (((Number) reply[1]).intValue() != BAP_ADDRESS || (!globalClear && !pictureRequest(reply, p)))
            return false;
        reply[0] = new Long(p.handle);
        reply[2] = new Integer(PORTABLE_MEDIA);
        reply[3] = new Integer(NORMAL_PICTURE);
        reply[4] = p.locator;
        return true;
    }

    private synchronized void pictureExchange(String event, Object id, Object address, Object source, String result) {
        if (!dozor.Diagnostics.active()) return;
        String details = " id=" + id + " address=" + address + " source=" + source + result;
        String signature = dozor.Diagnostics.sessionNumber() + details;
        if ("cover_request".equals(event)) {
            if (lastRequest.equals(signature)) return;
            lastRequest = signature;
        } else {
            if (lastReply.equals(signature)) return;
            lastReply = signature;
        }
        Log.log("TP25 audio " + event + details);
    }

    private void send(Picture p) throws Exception {
        sendPicture.invoke(pictureService, new Object[]{new Long(p == null ? -1 : p.handle),
            new Integer(BAP_ADDRESS), new Integer(p == null ? 0 : PORTABLE_MEDIA),
            new Integer(p == null ? NO_PICTURE : NORMAL_PICTURE), p == null ? null : p.locator});
    }

    private void clearPicture() throws Exception {
        if (currentPicture == null) return;
        currentPicture = null;
        requestedPicture = null;
        try { send(null); }
        finally {
            try { refresh(ACTIVE_SOURCE); }
            finally { refresh(STATION_HANDLE); }
        }
        Log.log("TP25 audio cover=cleared");
    }

    private void pictureFailure(Throwable problem) {
        pictureErrors++;
        if (pictureErrors >= 3) pictureDisabled = true;
        try { clearPicture(); } catch (Exception ignored) {}
        Log.log("TP25 audio cover=" + (pictureDisabled ? "disabled" : "error") +
            " cause=" + problem.getClass().getName());
    }

    private Stage bind(int id) throws Exception {
        Object unit = method(dispatcher.getClass(), "getLogicalControlUnit", new Class[]{Integer.TYPE})
            .invoke(dispatcher, new Object[]{new Integer(AUDIO_SD)});
        if (unit == null) return null;
        Object data = call(unit, "getContextDataPool");
        if (data == null) return null;
        Object target = method(data.getClass(), "getStage", new Class[]{Integer.TYPE})
            .invoke(data, new Object[]{new Integer(id)});
        if (target == null) return null;
        Stage stage = new Stage(id, target);
        stage.setDelegate.invoke(target, new Object[]{stage.wrapped});
        return stage;
    }

    private void refresh(int id) throws Exception {
        refresh.invoke(dispatcher, new Object[]{new Integer(AUDIO_SD), new Integer(id), new Integer(-1)});
    }

    private final class Stage implements InvocationHandler {
        final int id;
        final Object target, original, wrapped;
        final Field context;
        final Method setDelegate;
        private Object listener, wrappedListener;

        Stage(int id, Object target) throws Exception {
            this.id = id; this.target = target;
            context = field(target.getClass(), "context");
            original = context.get(target);
            Method[] methods = target.getClass().getMethods();
            Method setter = null;
            for (int i = 0; i < methods.length; i++) {
                Class[] parameters = methods[i].getParameterTypes();
                if ("setDelegate".equals(methods[i].getName()) && parameters.length == 1 &&
                        parameters[0].isInterface() && parameters[0].isInstance(original)) {
                    setter = methods[i];
                    break;
                }
            }
            if (setter == null) throw new NoSuchMethodException("AudioSD setDelegate");
            setDelegate = setter;
            setDelegate.setAccessible(true);
            wrapped = wrap(setDelegate.getParameterTypes()[0], this);
        }

        boolean installed() throws Exception { return context.get(target) == wrapped; }
        void restore() {
            try {
                if (installed()) setDelegate.invoke(target, new Object[]{original});
            } catch (Exception ignored) {}
        }

        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, name, args);
            Object value = forward(original, method, args);
            if (!"getPropertyListener".equals(name) || value == null || !method.getReturnType().isInterface()) return value;
            synchronized (this) {
                if (value == listener && wrappedListener != null) return wrappedListener;
                final Object delegate = value;
                wrappedListener = wrap(method.getReturnType(), new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        if (method.getDeclaringClass() == Object.class)
                            return proxyObject(proxy, method.getName(), args);
                        return forward(delegate, method, outgoing(id, method.getName(), args));
                    }
                });
                listener = value;
                return wrappedListener;
            }
        }
    }

    private Object[] outgoing(int id, String method, Object[] args) {
        if (!active || !"statusProperty".equals(method) || args == null || args.length == 0 || args[0] == null) return args;
        try {
            if (!isCarPlayAudio()) return args;
            Track snapshot = track;
            Picture picture = currentPicture;
            if (snapshot.title.length() == 0 ||
                    ((id == STATION_HANDLE || id == ACTIVE_SOURCE) && picture == null) ||
                    (id == PLAY_POSITION && !snapshot.hasProgress())) return args;
            Object entity = args[0].getClass().newInstance();
            if (id == STATION_INFO) {
                putText(entity, "primaryInformation", "pi_Type", snapshot.title, 72, 0);
                putText(entity, "secondaryInformation", "si_Type", snapshot.artist, 73, 0);
                putText(entity, "tertiaryInformation", "ti_Type", snapshot.album, 74, 5);
                putText(entity, "quaternaryInformation", "qi_Type", "", 0, 5);
            } else if (id == PLAY_POSITION) {
                field(entity.getClass(), "timePosition").setInt(entity, snapshot.position);
                field(entity.getClass(), "totalPlayTime").setInt(entity, snapshot.duration);
            } else {
                Field[] fields = entity.getClass().getFields();
                for (int i = 0; i < fields.length; i++) {
                    if (!Modifier.isStatic(fields[i].getModifiers()))
                        fields[i].set(entity, fields[i].get(args[0]));
                }
                if (id == ACTIVE_SOURCE) field(entity.getClass(), "sourceType").setInt(entity, PORTABLE_MEDIA);
                else field(entity.getClass(), "fsgHandle").setInt(entity, picture.handle);
            }
            Object[] result = (Object[]) args.clone();
            result[0] = entity;
            return result;
        } catch (Exception problem) {
            stationFailure(problem);
            return args;
        } catch (LinkageError problem) {
            stationFailure(problem);
            return args;
        }
    }

    private void stationFailure(Throwable problem) {
        if (textError) return;
        textError = true;
        Log.log("TP25 audio station=passthrough error=" + problem.getClass().getName());
    }

    private static void putText(Object entity, String member, String category, String value, int type, int empty)
            throws Exception {
        Object target = field(entity.getClass(), member).get(entity);
        if (value.length() == 0) {
            call(target, "setEmptyString");
        } else {
            method(target.getClass(), "setContent", new Class[]{String.class}).invoke(target, new Object[]{value});
        }
        field(entity.getClass(), category).setInt(entity, value.length() == 0 ? empty : type);
    }

    private void disconnect() {
        active = false;
        resetTrack();
        try { clearPicture(); } catch (Exception ignored) {}
        if (station != null) station.restore();
        if (pictureSource != null) pictureSource.restore();
        if (handle != null) handle.restore();
        if (progress != null) progress.restore();
        if (media == null) return;
        try { refresh(STATION_INFO); } catch (Exception ignored) {}
        if (progress != null) {
            try { refresh(PLAY_POSITION); } catch (Exception ignored) {}
        }
        try { clearMedia.invoke(media, new Object[]{mediaAttributes, mediaListener}); } catch (Exception ignored) {}
        try { dsi.removeResponseListener(null, mediaListenerType, mediaListener); } catch (Exception ignored) {}
        if (pictureListener != null) {
            try { dsi.removeResponseListener(null, pictureListenerType, pictureListener); } catch (Exception ignored) {}
        }
        if (pictureInterceptor != null) {
            try {
                method(dsi.getClass(), "removeServiceInterceptor", new Class[]{Class.class, pictureInterceptorType})
                    .invoke(dsi, new Object[]{Class.forName(PICTURES), pictureInterceptor});
            } catch (Exception ignored) {}
        }
        media = null; station = null; pictureSource = null; handle = null; progress = null; pictureService = null;
        pictureListener = null; pictureInterceptor = null; displayed = EMPTY;
        displayedDuration = 0; displayedPosition = -1; progressRetry = 0L;
        pictureState = "";
        resetTrack();
    }

    static File localCover(String path) throws IOException {
        if (path.length() > 512) return null;
        if (path.startsWith("file:/")) {
            try {
                URI uri = new URI(path);
                if (uri.getAuthority() != null || uri.getQuery() != null || uri.getFragment() != null) return null;
                path = uri.getPath();
            } catch (URISyntaxException invalid) {
                // Some DSI locators use an unescaped local path after file:.
                path = path.startsWith("file:///") ? path.substring(7) : path.substring(5);
                if (path.indexOf('?') >= 0 || path.indexOf('#') >= 0) return null;
            }
        }
        if (path == null || !path.startsWith("/") || path.startsWith("//") || path.indexOf(0) >= 0) return null;
        File file = new File(path).getCanonicalFile();
        long length = file.length();
        return file.isFile() && length >= 8 && length <= MAX_ART ? file : null;
    }

    static boolean imageHeader(File file) throws IOException {
        FileInputStream stream = new FileInputStream(file);
        try {
            int first = stream.read();
            if (first == 137) {
                byte[] marker = {80, 78, 71, 13, 10, 26, 10};
                for (int i = 0; i < marker.length; i++)
                    if (stream.read() != (marker[i] & 255)) return false;
                return true;
            }
            return first == 255 && stream.read() == 216 && stream.read() == 255;
        } finally { stream.close(); }
    }

    static String clipText(String value) {
        StringBuffer out = new StringBuffer();
        int bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 || (c >= 127 && c < 160)) continue;
            boolean pair = c >= 0xd800 && c <= 0xdbff && i + 1 < value.length() &&
                value.charAt(i + 1) >= 0xdc00 && value.charAt(i + 1) <= 0xdfff;
            if (!pair && c >= 0xd800 && c <= 0xdfff) continue;
            int width = pair ? 4 : c < 128 ? 1 : c < 2048 ? 2 : 3;
            if (bytes + width > 73) break;
            out.append(c);
            if (pair) out.append(value.charAt(++i));
            bytes += width;
        }
        return out.toString().trim();
    }

    private static String text(Object value, String name) throws Exception { return clipText(stringField(value, name)); }
    private static String stringField(Object value, String name) throws Exception {
        Object member = field(value.getClass(), name).get(value);
        return member instanceof String ? (String) member : "";
    }
    private static Object call(Object target, String name) throws Exception {
        return method(target.getClass(), name, NO_TYPES).invoke(target, NO_ARGS);
    }
    private static Method method(Class type, String name, Class[] parameters) throws Exception {
        Method result = type.getMethod(name, parameters);
        result.setAccessible(true);
        return result;
    }
    private static Field field(Class type, String name) throws Exception {
        for (Class current = type; current != null; current = current.getSuperclass()) {
            try {
                Field result = current.getDeclaredField(name);
                result.setAccessible(true);
                return result;
            } catch (NoSuchFieldException missing) {}
        }
        throw new NoSuchFieldException(name);
    }
    private static Object wrap(Class type, InvocationHandler handler) {
        ClassLoader loader = type.getClassLoader();
        if (loader == null) loader = CarPlayAudio.class.getClassLoader();
        return Proxy.newProxyInstance(loader, new Class[]{type}, handler);
    }
    private static Object proxyObject(Object proxy, String name, Object[] args) {
        if ("equals".equals(name)) return Boolean.valueOf(proxy == args[0]);
        if ("hashCode".equals(name)) return new Integer(System.identityHashCode(proxy));
        return "Touareg+ CarPlay audio";
    }
    private static Object forward(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException problem) { throw problem.getTargetException(); }
    }
}
