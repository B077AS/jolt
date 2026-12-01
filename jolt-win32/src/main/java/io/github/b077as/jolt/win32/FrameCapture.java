package io.github.b077as.jolt.win32;

import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.internal.ffi.Guid;
import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * The pixels of a web view that draws into a Windows.UI.Composition visual (WebView2 visual hosting): the visual is captured with
 * Windows.Graphics.Capture, every changed frame is read back through a staging texture, compared with the previous one, and the
 * changed rectangle is kept in a buffer until {@link #take} copies it to where the toolkit wants it. It is what Microsoft's own
 * WPF {@code WebView2CompositionControl} does, with the frames going to a JavaFX image instead of a WPF one.
 *
 * <p>The interface IDs and vtable slots of the Windows Runtime and Direct3D 11 interfaces come from the system's
 * {@code .winmd} metadata (the order of the methods in an interface is its vtable order) and from {@code d3d11.h}. A wrong slot crashes
 * the process, so each constant says what it is.
 *
 * <p>{@link #shared()} and everything on a visual must run on the UI thread (the Windows.UI.Composition objects belong to it, and it
 * needs a message loop, which JavaFX has). A capture thread of its own reads the frames.
 */
final class FrameCapture {

    private static final System.Logger LOG = System.getLogger("io.github.b077as.jolt.win32");

    private static final StructLayout SIZE_INT32 = MemoryLayout.structLayout(JAVA_INT.withName("w"), JAVA_INT.withName("h"));
    private static final StructLayout VECTOR2 = MemoryLayout.structLayout(JAVA_FLOAT.withName("x"), JAVA_FLOAT.withName("y"));
    private static final StructLayout QUEUE_OPTIONS = MemoryLayout.structLayout(
            JAVA_INT.withName("size"), JAVA_INT.withName("thread"), JAVA_INT.withName("apartment"));

    private static final SymbolLookup COREMESSAGING = SymbolLookup.libraryLookup("CoreMessaging.dll", Arena.global());
    private static final SymbolLookup COMBASE = SymbolLookup.libraryLookup("combase.dll", Arena.global());
    private static final SymbolLookup D3D11 = SymbolLookup.libraryLookup("d3d11.dll", Arena.global());

    // HRESULT CreateDispatcherQueueController(DispatcherQueueOptions options, IDispatcherQueueController** controller)
    private static final MethodHandle CREATE_DISPATCHER_QUEUE = Native.downcall(COREMESSAGING, "CreateDispatcherQueueController",
            FunctionDescriptor.of(JAVA_INT, QUEUE_OPTIONS, ADDRESS));
    // HRESULT WindowsCreateString(PCNZWCH, UINT32 length, HSTRING*)
    private static final MethodHandle CREATE_STRING = Native.downcall(COMBASE, "WindowsCreateString",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    // HRESULT RoActivateInstance(HSTRING, IInspectable**)
    private static final MethodHandle ACTIVATE_INSTANCE = Native.downcall(COMBASE, "RoActivateInstance",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    // HRESULT RoGetActivationFactory(HSTRING, REFIID, void**)
    private static final MethodHandle GET_ACTIVATION_FACTORY = Native.downcall(COMBASE, "RoGetActivationFactory",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle CREATE_DEVICE = Native.downcall(D3D11, "D3D11CreateDevice", FunctionDescriptor.of(JAVA_INT,
            ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    // HRESULT CreateDirect3D11DeviceFromDXGIDevice(IDXGIDevice*, IInspectable**)
    private static final MethodHandle WRAP_DEVICE = Native.downcall(D3D11, "CreateDirect3D11DeviceFromDXGIDevice",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));

    // IIDs (winmd: Windows.UI.Composition, Windows.Graphics.Capture, Windows.Graphics.DirectX.Direct3D11) and d3d11.h / dxgi.h
    private static final String IID_COMPOSITOR = "b403ca50-7f8c-4e83-985f-cc45060036d8";
    private static final String IID_VISUAL = "117e202d-a859-4c89-873b-c2aa566788e3";
    private static final String IID_CAPTURE_ITEM_STATICS = "a87ebea5-457c-5788-ab47-0cf1d3637e74";
    private static final String IID_FRAME_POOL_STATICS2 = "589b103f-6bbc-5df5-a991-02e28b3b66d5";
    private static final String IID_CAPTURE_SESSION2 = "2c39ae40-7d2e-5044-804e-8b6799d4cf9e";
    private static final String IID_CAPTURE_SESSION3 = "f2cdd966-22ae-5ea1-9596-3a289344c3be";
    private static final String IID_CAPTURE_SESSION5 = "67c0ea62-1f85-5061-925a-239be0ac09cb";
    private static final String IID_CLOSABLE = "30d5a829-7fa4-4026-83bb-d75bae4ea99e";
    private static final String IID_DXGI_INTERFACE_ACCESS = "a9b3d012-3df2-4ee3-b8d1-8695f457d3c1";
    private static final String IID_DXGI_DEVICE = "54ec77fa-1377-44e6-8c32-88fd5f44c84c";
    private static final String IID_DIRECT3D_DEVICE = "a37624ab-8d5f-4650-9d3e-9eae3d9bc670";
    private static final String IID_MULTITHREAD = "9b7e4e00-342c-4106-a19f-4f2704f689f0";
    private static final MemorySegment IID_TEXTURE2D = Arena.global().allocateFrom(JAVA_BYTE, Guid.bytes("6f15aaf2-d208-4e89-9ab4-489535d34f9c"));

    // vtable slots: IInspectable is 0..5, so a WinRT interface's own methods start at 6
    private static final int COMPOSITOR_CREATE_CONTAINER_VISUAL = 9;
    private static final int VISUAL_PUT_SIZE = 36;
    private static final int CAPTURE_ITEM_STATICS_CREATE_FROM_VISUAL = 6;
    private static final int FRAME_POOL_STATICS2_CREATE_FREE_THREADED = 6;
    private static final int FRAME_POOL_RECREATE = 6;
    private static final int FRAME_POOL_TRY_GET_NEXT_FRAME = 7;
    private static final int FRAME_POOL_ADD_FRAME_ARRIVED = 8;
    private static final int FRAME_POOL_CREATE_CAPTURE_SESSION = 10;
    private static final int FRAME_GET_SURFACE = 6;
    private static final int SESSION_START_CAPTURE = 6;
    private static final int SESSION2_PUT_CURSOR_CAPTURE_ENABLED = 7;
    private static final int SESSION3_PUT_BORDER_REQUIRED = 7;
    private static final int SESSION5_PUT_MIN_UPDATE_INTERVAL = 7;
    private static final int CLOSABLE_CLOSE = 6;
    private static final int DXGI_INTERFACE_ACCESS_GET_INTERFACE = 3;
    private static final int MULTITHREAD_SET_PROTECTED = 5;
    // ID3D11Device / ID3D11DeviceContext / ID3D11Texture2D (IUnknown is 0..2)
    private static final int DEVICE_CREATE_TEXTURE2D = 5;
    private static final int CONTEXT_MAP = 14;
    private static final int CONTEXT_UNMAP = 15;
    private static final int CONTEXT_COPY_SUBRESOURCE_REGION = 46;
    private static final int TEXTURE2D_GET_DESC = 10;

    private static final int DXGI_FORMAT_B8G8R8A8_UNORM = 87;
    private static final int D3D11_USAGE_STAGING = 3;
    private static final int D3D11_CPU_ACCESS_READ = 0x20000;
    private static final int D3D11_MAP_READ = 1;
    private static final int POOL_BUFFERS = 2;
    /** The frame pool is rounded up to this many pixels so a window that is being resized does not rebuild it on every step. */
    private static final int POOL_GRANULE = 256;

    // ---- what all views share ----

    private static MemorySegment compositor, device, context, winrtDevice, itemStatics, poolStatics;
    private static final Object CONTEXT_LOCK = new Object();

    /** The compositor and the Direct3D device; created on the first call, which must be on the UI thread (it gets a dispatcher queue). */
    static synchronized void ensureShared() {
        if (compositor != null) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment options = arena.allocate(QUEUE_OPTIONS);
            options.set(JAVA_INT, 0, (int) QUEUE_OPTIONS.byteSize());
            options.set(JAVA_INT, 4, 2); // DQTYPE_THREAD_CURRENT: the queue of the thread that is running its message loop
            options.set(JAVA_INT, 8, 0); // DQTAT_COM_NONE
            int hr = (int) invoke(CREATE_DISPATCHER_QUEUE, options, arena.allocate(ADDRESS));
            if (hr < 0 && hr != 0x80070005 /* the thread already has one (E_ACCESSDENIED) */) {
                throw new JoltException("CreateDispatcherQueueController failed: " + Com.hex(hr));
            }
        }
        MemorySegment inspectable = out(p -> activate("Windows.UI.Composition.Compositor", p), "creating the compositor");
        MemorySegment newCompositor = Com.queryInterface(inspectable, IID_COMPOSITOR);
        Com.release(inspectable);
        if (newCompositor.equals(MemorySegment.NULL)) {
            throw new JoltException("this Windows has no Windows.UI.Composition compositor");
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment dev = arena.allocate(ADDRESS);
            MemorySegment level = arena.allocate(JAVA_INT);
            MemorySegment ctx = arena.allocate(ADDRESS);
            int hr = (int) invoke(CREATE_DEVICE, MemorySegment.NULL, 1 /* D3D_DRIVER_TYPE_HARDWARE */, MemorySegment.NULL,
                    0x20 /* D3D11_CREATE_DEVICE_BGRA_SUPPORT */, MemorySegment.NULL, 0, 7 /* D3D11_SDK_VERSION */, dev, level, ctx);
            if (hr < 0) { // no GPU (a virtual machine): the software rasterizer still works, only slower
                hr = (int) invoke(CREATE_DEVICE, MemorySegment.NULL, 5 /* D3D_DRIVER_TYPE_WARP */, MemorySegment.NULL, 0x20,
                        MemorySegment.NULL, 0, 7, dev, level, ctx);
            }
            Com.check("D3D11CreateDevice", hr);
            device = Native.readPointer(dev);
            context = Native.readPointer(ctx);
        }
        MemorySegment multithread = Com.queryInterface(device, IID_MULTITHREAD);
        if (!multithread.equals(MemorySegment.NULL)) { // the capture session uses the device from threads of its own
            Com.call(multithread, MULTITHREAD_SET_PROTECTED, Com.HR_INT, 1);
            Com.release(multithread);
        }
        MemorySegment dxgi = Com.queryInterface(device, IID_DXGI_DEVICE);
        MemorySegment wrapped = out(p -> (int) invoke(WRAP_DEVICE, dxgi, p), "CreateDirect3D11DeviceFromDXGIDevice");
        Com.release(dxgi);
        winrtDevice = Com.queryInterface(wrapped, IID_DIRECT3D_DEVICE);
        Com.release(wrapped);
        itemStatics = out(p -> factory("Windows.Graphics.Capture.GraphicsCaptureItem", IID_CAPTURE_ITEM_STATICS, p), "GraphicsCaptureItem factory");
        poolStatics = out(p -> factory("Windows.Graphics.Capture.Direct3D11CaptureFramePool", IID_FRAME_POOL_STATICS2, p), "frame pool factory");
        compositor = newCompositor; // last: the others are in place when this is seen
    }

    /** Whether this system can do it at all (Windows 10 1903 or later with a compositor); never throws. */
    static boolean isAvailable() {
        try {
            ensureShared();
            return true;
        } catch (Throwable t) {
            LOG.log(System.Logger.Level.WARNING, "off-screen web views are not available: " + t);
            return false;
        }
    }

    static MemorySegment newVisual() {
        ensureShared();
        return out(p -> Com.call(compositor, COMPOSITOR_CREATE_CONTAINER_VISUAL, Com.HR_PTR, p), "CreateContainerVisual");
    }

    static void sizeVisual(MemorySegment visual, int width, int height) {
        MemorySegment v = Com.queryInterface(visual, IID_VISUAL);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment size = arena.allocate(VECTOR2);
            size.set(JAVA_FLOAT, 0, width);
            size.set(JAVA_FLOAT, 4, height);
            Com.check("Visual.put_Size", Com.call(v, VISUAL_PUT_SIZE, FunctionDescriptor.of(JAVA_INT, ADDRESS, VECTOR2), size));
        } finally {
            Com.release(v);
        }
    }

    private static MemorySegment hstring(String text) {
        try (Arena arena = Arena.ofConfined()) {
            return out(p -> (int) invoke(CREATE_STRING, Native.allocWide(arena, text), text.length(), p), "WindowsCreateString");
        }
    }

    private static int activate(String className, MemorySegment out) {
        return (int) invoke(ACTIVATE_INSTANCE, hstring(className), out);
    }

    private static int factory(String className, String iid, MemorySegment out) {
        try (Arena arena = Arena.ofConfined()) {
            return (int) invoke(GET_ACTIVATION_FACTORY, hstring(className), arena.allocateFrom(JAVA_BYTE, Guid.bytes(iid)), out);
        }
    }

    private static Object invoke(MethodHandle handle, Object... arguments) {
        try {
            return handle.invokeWithArguments(arguments);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Calls something that returns an HRESULT and a pointer through its last argument; returns the pointer (a reference the caller owns). */
    private static MemorySegment out(Function<MemorySegment, Integer> call, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pointer = arena.allocate(ADDRESS);
            Com.check(what, call.apply(pointer));
            return Native.readPointer(pointer);
        }
    }

    /**
     * The IID of {@code TypedEventHandler<Direct3D11CaptureFramePool, Object>}: a parameterised Windows Runtime interface, so its id is a
     * name-based UUID (version 5) of its signature, as the Windows Runtime defines it.
     */
    private static String frameArrivedIid() {
        String signature = "pinterface({9de1c534-6ae1-11e0-84e1-18a905bcc53f};"
                + "rc(Windows.Graphics.Capture.Direct3D11CaptureFramePool;{24eb6d22-1975-422e-82e7-780dbd8ddf24});cinterface(IInspectable))";
        UUID namespace = UUID.fromString("11f47ad5-7b73-42c0-abae-878b1e16adee");
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(ByteBuffer.allocate(16).putLong(namespace.getMostSignificantBits()).putLong(namespace.getLeastSignificantBits()).array());
            sha1.update(signature.getBytes(StandardCharsets.UTF_8));
            ByteBuffer hash = ByteBuffer.wrap(sha1.digest()).order(ByteOrder.BIG_ENDIAN);
            long high = (hash.getLong(0) & ~0xF000L) | 0x5000L;
            long low = (hash.getLong(8) & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
            return new UUID(high, low).toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    // ---- one capture ----

    private final Consumer<Runnable> deferFree;
    private final Runnable frameReady;
    private final Semaphore signal = new Semaphore(0);
    private final MemorySegment item;
    private final MemorySegment pool;
    private final MemorySegment session;
    private final ComHandler arrived;
    private final Thread thread;
    private volatile boolean running = true;
    private volatile boolean paused;
    private volatile int[] poolResize;

    private final Object lock = new Object();
    private Arena shadowArena;
    /** The newest frame, tightly packed at {@code shadowStride} bytes per row; guarded by {@link #lock}. */
    private MemorySegment shadow;
    private int shadowStride;
    /** Size of the page inside the shadow buffer, and of the buffer; guarded by {@link #lock}. */
    private int contentWidth, contentHeight, shadowWidth, shadowHeight;
    private int dirtyX0, dirtyY0, dirtyX1, dirtyY1;
    private boolean dirty;
    private MemorySegment lastTarget = MemorySegment.NULL;
    private long lastTargetSize;

    private volatile int targetWidth, targetHeight, poolWidth, poolHeight;
    private MemorySegment staging = MemorySegment.NULL;
    private int stagingWidth, stagingHeight;

    /** Counters for diagnostics and tests. */
    volatile long frames, changedFrames;

    /** UI thread. @param visual the visual the web view draws into, already sized to {@code width} x {@code height} */
    FrameCapture(MemorySegment visual, int width, int height, Runnable frameReady, Consumer<Runnable> deferFree) {
        ensureShared();
        this.frameReady = frameReady;
        this.deferFree = deferFree;
        targetWidth = width;
        targetHeight = height;
        poolWidth = capacity(width);
        poolHeight = capacity(height);
        item = out(p -> Com.call(itemStatics, CAPTURE_ITEM_STATICS_CREATE_FROM_VISUAL, Com.HR_PTR_PTR, visual, p), "GraphicsCaptureItem.CreateFromVisual");
        pool = createPool(poolWidth, poolHeight);
        session = out(p -> Com.call(pool, FRAME_POOL_CREATE_CAPTURE_SESSION, Com.HR_PTR_PTR, item, p), "CreateCaptureSession");
        // Newer Windows only; where an interface is missing the defaults stay (a border is not drawn for a visual anyway)
        optional(IID_CAPTURE_SESSION2, SESSION2_PUT_CURSOR_CAPTURE_ENABLED, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_BYTE), (byte) 0);
        optional(IID_CAPTURE_SESSION3, SESSION3_PUT_BORDER_REQUIRED, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_BYTE), (byte) 0);
        // Without this Windows delivers at most about 48 frames a second on a 144 Hz screen (Windows 11 24H2 and later)
        optional(IID_CAPTURE_SESSION5, SESSION5_PUT_MIN_UPDATE_INTERVAL, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG), 10_000L);
        arrived = ComHandler.agilePtrPtr(frameArrivedIid(), (sender, args) -> signal.release(), deferFree);
        try (Arena arena = Arena.ofConfined()) {
            Com.check("add_FrameArrived", Com.call(pool, FRAME_POOL_ADD_FRAME_ARRIVED, Com.HR_PTR_PTR, arrived.object, arena.allocate(JAVA_LONG)));
        }
        Com.check("StartCapture", Com.call(session, SESSION_START_CAPTURE, Com.HR_VOID));
        thread = Thread.ofPlatform().daemon().name("jolt-frame-capture").start(this::loop);
    }

    private static int capacity(int pixels) {
        return Math.max(POOL_GRANULE, (pixels + POOL_GRANULE - 1) / POOL_GRANULE * POOL_GRANULE);
    }

    private MemorySegment createPool(int width, int height) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment size = arena.allocate(SIZE_INT32);
            size.set(JAVA_INT, 0, width);
            size.set(JAVA_INT, 4, height);
            return out(p -> Com.call(poolStatics, FRAME_POOL_STATICS2_CREATE_FREE_THREADED,
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, SIZE_INT32, ADDRESS),
                    winrtDevice, DXGI_FORMAT_B8G8R8A8_UNORM, POOL_BUFFERS, size, p), "CreateFreeThreaded");
        }
    }

    private void optional(String iid, int slot, FunctionDescriptor descriptor, Object value) {
        MemorySegment extra = Com.queryInterface(session, iid);
        if (extra.equals(MemorySegment.NULL)) {
            return;
        }
        try {
            int hr = Com.call(extra, slot, descriptor, value);
            if (hr < 0) {
                LOG.log(System.Logger.Level.DEBUG, "capture setting {0} not applied: {1}", iid, Com.hex(hr));
            }
        } finally {
            Com.release(extra);
        }
    }

    /** While paused the frames are dropped and the last pixels stay, so a view that comes back does not flash blank. */
    void setPaused(boolean paused) {
        this.paused = paused;
    }

    /** The page has a new size in pixels. The frame pool is only rebuilt when the page outgrows it. UI thread. */
    void resize(int width, int height) {
        targetWidth = width;
        targetHeight = height;
        int wide = capacity(width), high = capacity(height);
        if (wide > poolWidth || high > poolHeight || poolWidth - wide >= 768 || poolHeight - high >= 768) {
            poolWidth = wide;
            poolHeight = high;
            poolResize = new int[] {wide, high};
            signal.release();
        }
    }

    /**
     * Copies what changed since the last call into {@code target} (premultiplied BGRA, {@code strideBytes} per row, a buffer that
     * holds at least {@code width} x {@code height} pixels). Everything is copied for a new buffer. Returns the changed rectangle
     * {@code {x, y, w, h}} or {@code null}.
     */
    int[] take(MemorySegment target, int strideBytes, int width, int height) {
        synchronized (lock) {
            if (shadow == null) {
                return null;
            }
            boolean fresh = !target.equals(lastTarget) || target.byteSize() != lastTargetSize;
            int w = Math.min(contentWidth, width), h = Math.min(contentHeight, height);
            if (fresh) {
                lastTarget = target;
                lastTargetSize = target.byteSize();
                dirty = true;
                dirtyX0 = 0;
                dirtyY0 = 0;
                dirtyX1 = w;
                dirtyY1 = h;
            }
            if (!dirty) {
                return null;
            }
            int x0 = Math.max(0, dirtyX0), y0 = Math.max(0, dirtyY0), x1 = Math.min(w, dirtyX1), y1 = Math.min(h, dirtyY1);
            dirty = false;
            if (x1 <= x0 || y1 <= y0) {
                return null;
            }
            long bytes = (long) (x1 - x0) * 4;
            for (int y = y0; y < y1; y++) {
                MemorySegment.copy(shadow, (long) y * shadowStride + (long) x0 * 4, target, (long) y * strideBytes + (long) x0 * 4, bytes);
            }
            return new int[] {x0, y0, x1 - x0, y1 - y0};
        }
    }

    // ---- the capture thread ----

    private void loop() {
        while (running) {
            try {
                signal.tryAcquire(100, TimeUnit.MILLISECONDS);
                signal.drainPermits();
                int[] resize = poolResize;
                if (resize != null) {
                    poolResize = null;
                    recreatePool(resize[0], resize[1]);
                }
                MemorySegment newest = MemorySegment.NULL;
                while (running) {
                    MemorySegment frame = nextFrame();
                    if (frame.equals(MemorySegment.NULL)) {
                        break;
                    }
                    if (!newest.equals(MemorySegment.NULL)) {
                        closeFrame(newest); // a newer one is already there
                    }
                    newest = frame;
                }
                if (!newest.equals(MemorySegment.NULL)) {
                    try {
                        read(newest);
                    } finally {
                        closeFrame(newest);
                    }
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                LOG.log(System.Logger.Level.ERROR, "reading a frame of the web view failed", t);
                try {
                    Thread.sleep(250); // not in a tight loop if something is persistently wrong
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    private MemorySegment nextFrame() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment frame = arena.allocate(ADDRESS);
            if (Com.call(pool, FRAME_POOL_TRY_GET_NEXT_FRAME, Com.HR_PTR, frame) < 0) {
                return MemorySegment.NULL;
            }
            return Native.readPointer(frame);
        }
    }

    private void recreatePool(int width, int height) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment size = arena.allocate(SIZE_INT32);
            size.set(JAVA_INT, 0, width);
            size.set(JAVA_INT, 4, height);
            Com.check("Recreate", Com.call(pool, FRAME_POOL_RECREATE,
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, SIZE_INT32),
                    winrtDevice, DXGI_FORMAT_B8G8R8A8_UNORM, POOL_BUFFERS, size));
        }
    }

    private static void closeFrame(MemorySegment frame) {
        MemorySegment closable = Com.queryInterface(frame, IID_CLOSABLE);
        if (!closable.equals(MemorySegment.NULL)) {
            Com.call(closable, CLOSABLE_CLOSE, Com.HR_VOID); // hands the frame's buffer back to the pool
            Com.release(closable);
        }
        Com.release(frame);
    }

    private void read(MemorySegment frame) {
        if (paused) {
            return; // a view that is not shown gets blank frames, which must not replace what it last showed
        }
        frames++;
        MemorySegment surface = out(p -> Com.call(frame, FRAME_GET_SURFACE, Com.HR_PTR, p), "frame.Surface");
        MemorySegment access = Com.queryInterface(surface, IID_DXGI_INTERFACE_ACCESS);
        MemorySegment texture = MemorySegment.NULL;
        try (Arena arena = Arena.ofConfined()) {
            texture = out(p -> Com.call(access, DXGI_INTERFACE_ACCESS_GET_INTERFACE, Com.HR_PTR_PTR, IID_TEXTURE2D, p), "GetInterface(ID3D11Texture2D)");
            MemorySegment desc = arena.allocate(44, 4); // D3D11_TEXTURE2D_DESC: eleven 32-bit values
            Com.call(texture, TEXTURE2D_GET_DESC, Com.HR_PTR, desc); // returns void
            int width = desc.get(JAVA_INT, 0), height = desc.get(JAVA_INT, 4);
            // The frame says how big the page is in "ContentSize", but for a visual it just repeats the pool's size: use ours
            int contentW = Math.max(1, Math.min(targetWidth, width)), contentH = Math.max(1, Math.min(targetHeight, height));
            synchronized (CONTEXT_LOCK) {
                if (staging.equals(MemorySegment.NULL) || stagingWidth != width || stagingHeight != height) {
                    if (!staging.equals(MemorySegment.NULL)) {
                        Com.release(staging);
                    }
                    desc.set(JAVA_INT, 28, D3D11_USAGE_STAGING);
                    desc.set(JAVA_INT, 32, 0);                          // BindFlags
                    desc.set(JAVA_INT, 36, D3D11_CPU_ACCESS_READ);
                    desc.set(JAVA_INT, 40, 0);                          // MiscFlags
                    staging = out(p -> Com.call(device, DEVICE_CREATE_TEXTURE2D, Com.HR_PTR_PTR_PTR, desc, MemorySegment.NULL, p), "CreateTexture2D(staging)");
                    stagingWidth = width;
                    stagingHeight = height;
                }
                MemorySegment box = arena.allocate(24, 4); // D3D11_BOX: left, top, front, right, bottom, back
                box.set(JAVA_INT, 12, contentW);
                box.set(JAVA_INT, 16, contentH);
                box.set(JAVA_INT, 20, 1);
                Com.call(context, CONTEXT_COPY_SUBRESOURCE_REGION, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT,
                        JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS), staging, 0, 0, 0, 0, texture, 0, box); // returns void
                MemorySegment mapped = arena.allocate(16, 8); // D3D11_MAPPED_SUBRESOURCE: pData, RowPitch, DepthPitch
                Com.check("Map", Com.call(context, CONTEXT_MAP,
                        FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS),
                        staging, 0, D3D11_MAP_READ, 0, mapped));
                try {
                    int pitch = mapped.get(JAVA_INT, 8);
                    MemorySegment source = mapped.get(ADDRESS, 0).reinterpret((long) pitch * contentH);
                    compare(source, pitch, contentW, contentH, width, height);
                } finally {
                    Com.call(context, CONTEXT_UNMAP, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT), staging, 0); // returns void
                }
            }
        } finally {
            if (!texture.equals(MemorySegment.NULL)) {
                Com.release(texture);
            }
            Com.release(access);
            Com.release(surface);
        }
        if (dirty) {
            frameReady.run();
        }
    }

    /** Finds what differs from the previous frame, keeps it, and notes the changed rectangle. Capture thread. */
    private void compare(MemorySegment source, int pitch, int width, int height, int bufferWidth, int bufferHeight) {
        int minX = width, minY = height, maxX = -1, maxY = -1;
        long row = (long) width * 4;
        synchronized (lock) {
            boolean fresh = shadow == null || shadowWidth != bufferWidth || shadowHeight != bufferHeight;
            if (fresh) {
                if (shadowArena != null) {
                    shadowArena.close();
                }
                shadowArena = Arena.ofShared();
                shadowWidth = bufferWidth;
                shadowHeight = bufferHeight;
                shadowStride = bufferWidth * 4;
                shadow = shadowArena.allocate((long) shadowStride * bufferHeight, 64);
            }
            if (fresh || contentWidth != width || contentHeight != height) {
                contentWidth = width;
                contentHeight = height;
                for (int y = 0; y < height; y++) {
                    MemorySegment.copy(source, (long) y * pitch, shadow, (long) y * shadowStride, row);
                }
                minX = 0;
                minY = 0;
                maxX = width - 1;
                maxY = height - 1;
            } else {
                for (int y = 0; y < height; y++) {
                    long from = (long) y * pitch, to = (long) y * shadowStride;
                    long first = MemorySegment.mismatch(source, from, from + row, shadow, to, to + row);
                    if (first < 0) {
                        continue;
                    }
                    int x0 = (int) (first / 4);
                    int x1 = width - 1;
                    while (x1 > x0 && source.get(JAVA_INT, from + x1 * 4L) == shadow.get(JAVA_INT, to + x1 * 4L)) {
                        x1--;
                    }
                    MemorySegment.copy(source, from + x0 * 4L, shadow, to + x0 * 4L, (x1 - x0 + 1) * 4L);
                    minX = Math.min(minX, x0);
                    maxX = Math.max(maxX, x1);
                    minY = Math.min(minY, y);
                    maxY = y;
                }
            }
            if (maxX >= 0) {
                changedFrames++;
                if (dirty) {
                    dirtyX0 = Math.min(dirtyX0, minX);
                    dirtyY0 = Math.min(dirtyY0, minY);
                    dirtyX1 = Math.max(dirtyX1, maxX + 1);
                    dirtyY1 = Math.max(dirtyY1, maxY + 1);
                } else {
                    dirty = true;
                    dirtyX0 = minX;
                    dirtyY0 = minY;
                    dirtyX1 = maxX + 1;
                    dirtyY1 = maxY + 1;
                }
            }
        }
    }

    /** Stops capturing and releases everything this capture holds. UI thread. */
    void close() {
        running = false;
        signal.release();
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (MemorySegment object : new MemorySegment[] {session, pool}) {
            MemorySegment closable = Com.queryInterface(object, IID_CLOSABLE);
            if (!closable.equals(MemorySegment.NULL)) {
                Com.call(closable, CLOSABLE_CLOSE, Com.HR_VOID);
                Com.release(closable);
            }
            Com.release(object);
        }
        Com.release(item);
        synchronized (CONTEXT_LOCK) {
            if (!staging.equals(MemorySegment.NULL)) {
                Com.release(staging);
                staging = MemorySegment.NULL;
            }
        }
        arrived.release();
        synchronized (lock) {
            shadow = null;
            if (shadowArena != null) {
                Arena arena = shadowArena;
                shadowArena = null;
                deferFree.accept(arena::close); // not while a take() on another call stack could still be reading it
            }
        }
    }
}
