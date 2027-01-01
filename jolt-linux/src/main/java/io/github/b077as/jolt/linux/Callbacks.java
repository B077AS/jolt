package io.github.b077as.jolt.linux;

import io.github.b077as.jolt.JoltException;
import io.github.b077as.jolt.internal.ffi.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * The native callbacks GTK and WebKit invoke: one upcall stub per kind, created once and kept for the life of the
 * process.
 *
 * <p>They must never be freed. GLib has a single default main context for the whole process, so a source or
 * async result queued by one {@code Application} can be dispatched during a later one. A stub tied to an
 * application's lifetime would then be a dangling function pointer and crash the JVM. Targets are found through
 * {@link Registry} by the id passed as {@code user_data}; a stale id simply resolves to nothing.
 */
final class Callbacks {

    /** {@code GSourceFunc}: user_data is the application id. */
    static final MemorySegment IDLE;
    /** {@code destroy} signal on the top-level window: user_data is the window id. */
    static final MemorySegment DESTROY;
    /** {@code window-state-event} on the top-level window (maximized or not): returns FALSE; user_data is the window id. */
    static final MemorySegment WINDOW_STATE;
    /** {@code delete-event} on the top-level window (the close button): returns TRUE to keep the window; user_data is the window id. */
    static final MemorySegment DELETE_EVENT;
    /** {@code script-message-received::<name>} on the content manager: user_data is the window id. */
    static final MemorySegment SCRIPT_MESSAGE;
    /** {@code close} signal on the web view (page called {@code window.close()}): user_data is the window id. */
    static final MemorySegment WEB_VIEW_CLOSE;
    /** {@code context-menu} signal: returns TRUE to suppress the menu. */
    static final MemorySegment CONTEXT_MENU;
    /** {@code decide-policy} on the web view: returns TRUE if the decision was made here. user_data is the window id. */
    static final MemorySegment DECIDE_POLICY;
    /** {@code permission-request} on the web view: returns TRUE if handled. user_data is the window id. */
    static final MemorySegment PERMISSION_REQUEST;
    /** {@code load-changed} on the web view: user_data is the window id. */
    static final MemorySegment LOAD_CHANGED;
    /** {@code load-failed} on the web view: returns FALSE, so WebKit shows its error page; user_data is the window id. */
    static final MemorySegment LOAD_FAILED;
    /** {@code web-process-terminated} on the web view: user_data is the window id. */
    static final MemorySegment PROCESS_TERMINATED;
    /** {@code download-started} on the web context: user_data is the application id. */
    static final MemorySegment DOWNLOAD_STARTED;
    /** {@code decide-destination} on a download: returns TRUE if taken care of; user_data is the window id. */
    static final MemorySegment DECIDE_DESTINATION;
    /** {@code WebKitURISchemeRequestCallback} for the app's own scheme: user_data is the application id. */
    static final MemorySegment URI_SCHEME_REQUEST;
    /** {@code GAsyncReadyCallback} for {@code webkit_web_view_evaluate_javascript}: user_data is the eval id. */
    static final MemorySegment EVAL_DONE;
    /** {@code GDBusSignalCallback} for the notification service's signals: user_data is the application id. */
    static final MemorySegment NOTIFY_SIGNAL;
    /** {@code GDBusInterfaceVTable.method_call} for the tray's exported objects: user_data is the tray's registry id. */
    static final MemorySegment DBUS_METHOD_CALL;
    /** {@code GDBusInterfaceVTable.get_property} for the tray's exported objects: returns a GVariant; user_data is the tray's registry id. */
    static final MemorySegment DBUS_GET_PROPERTY;
    /** {@code GtkClipboardGetFunc}: a program wants our clipboard content; user_data is the content's registry id. */
    static final MemorySegment CLIPBOARD_GET;
    /** {@code GtkClipboardClearFunc}: our content is no longer on the clipboard; user_data is the content's registry id. */
    static final MemorySegment CLIPBOARD_CLEAR;
    /** {@code owner-change} on the clipboard: user_data is the clipboard's registry id. */
    static final MemorySegment CLIPBOARD_OWNER_CHANGE;
    /** {@code drag-data-received} on the web view: something is being dragged over it and GTK delivers its data; user_data is the window id. */
    static final MemorySegment DRAG_DATA_RECEIVED;
    /** {@code drag-drop} on the web view: the user let go; returns FALSE so WebKit handles it too; user_data is the window id. */
    static final MemorySegment DRAG_DROP;
    /** {@code drag-data-get} on the web view: a drag target wants the data of our drag out; user_data is the window id. */
    static final MemorySegment DRAG_DATA_GET;
    /** {@code drag-end} on the web view: our drag out is over; user_data is the window id. */
    static final MemorySegment DRAG_END;
    /** {@code drag-failed} on the web view: our drag out was cancelled or dropped nowhere; returns FALSE; user_data is the window id. */
    static final MemorySegment DRAG_FAILED;
    /** {@code GLogFunc}: drops {@link Gtk#KNOWN_NOISE}, prints everything else as GLib would. */
    static final MemorySegment LOG;
    /** {@code damage-event} on an off-screen window: part of what it draws changed; returns FALSE; user_data is the window id. */
    static final MemorySegment DAMAGE;
    /** {@code show-option-menu} on the web view: a {@code <select>} was opened; returns TRUE if shown by us; user_data is the window id. */
    static final MemorySegment SHOW_OPTION_MENU;
    /** {@code draw} on a window's placeholder: returns TRUE; user_data is the window id. */
    static final MemorySegment PLACEHOLDER_DRAW;
    /** {@code GtkTickCallback} on a window's placeholder (its pulse): returns G_SOURCE_CONTINUE or G_SOURCE_REMOVE; user_data is the window id. */
    static final MemorySegment PLACEHOLDER_TICK;
    /** {@code button-press-event} on a window's placeholder: returns TRUE; user_data is the window id. */
    static final MemorySegment PLACEHOLDER_PRESS;

    static {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Arena forever = Arena.global();
        IDLE = stub(lookup, forever, "onIdle", MethodType.methodType(int.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS), 0);
        DESTROY = stub(lookup, forever, "onDestroy", MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS), 0);
        WINDOW_STATE = stub(lookup, forever, "onWindowState",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 0);
        DELETE_EVENT = stub(lookup, forever, "onDeleteEvent",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 0);
        SCRIPT_MESSAGE = stub(lookup, forever, "onScriptMessage",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS), 0);
        WEB_VIEW_CLOSE = stub(lookup, forever, "onWebViewClose",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS), 0);
        CONTEXT_MENU = stub(lookup, forever, "onContextMenu", MethodType.methodType(int.class, MemorySegment.class,
                        MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), 1);
        DECIDE_POLICY = stub(lookup, forever, "onDecidePolicy", MethodType.methodType(int.class, MemorySegment.class,
                        MemorySegment.class, int.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS), 0);
        PERMISSION_REQUEST = stub(lookup, forever, "onPermissionRequest", MethodType.methodType(int.class, MemorySegment.class,
                        MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 0);
        LOAD_CHANGED = stub(lookup, forever, "onLoadChanged",
                MethodType.methodType(void.class, MemorySegment.class, int.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS), 0);
        LOAD_FAILED = stub(lookup, forever, "onLoadFailed", MethodType.methodType(int.class, MemorySegment.class, int.class,
                        MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 0);
        PROCESS_TERMINATED = stub(lookup, forever, "onProcessTerminated",
                MethodType.methodType(void.class, MemorySegment.class, int.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS), 0);
        DOWNLOAD_STARTED = stub(lookup, forever, "onDownloadStarted",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS), 0);
        DECIDE_DESTINATION = stub(lookup, forever, "onDecideDestination",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 1);
        URI_SCHEME_REQUEST = stub(lookup, forever, "onUriSchemeRequest",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS), 0);
        EVAL_DONE = stub(lookup, forever, "onEvalDone",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS), 0);
        NOTIFY_SIGNAL = stub(lookup, forever, "onNotifySignal",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class,
                        MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), 0);
        DBUS_METHOD_CALL = stub(lookup, forever, "onDbusMethodCall",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class,
                        MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), 0);
        DBUS_GET_PROPERTY = stub(lookup, forever, "onDbusGetProperty",
                MethodType.methodType(MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class,
                        MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), 0);
        CLIPBOARD_GET = stub(lookup, forever, "onClipboardGet",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, int.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_INT, ADDRESS), 0);
        CLIPBOARD_CLEAR = stub(lookup, forever, "onClipboardClear",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS), 0);
        CLIPBOARD_OWNER_CHANGE = stub(lookup, forever, "onClipboardOwnerChange",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS), 0);
        DRAG_DATA_RECEIVED = stub(lookup, forever, "onDragDataReceived",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, int.class, int.class, MemorySegment.class,
                        int.class, int.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS), 0);
        DRAG_DROP = stub(lookup, forever, "onDragDrop",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, int.class, int.class, int.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS), 0);
        DRAG_DATA_GET = stub(lookup, forever, "onDragDataGet",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class, int.class, int.class,
                        MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS), 0);
        DRAG_END = stub(lookup, forever, "onDragEnd",
                MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS), 0);
        DRAG_FAILED = stub(lookup, forever, "onDragFailed",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, int.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS), 0);
        DAMAGE = stub(lookup, forever, "onDamage",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 0);
        SHOW_OPTION_MENU = stub(lookup, forever, "onShowOptionMenu",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), 0);
        PLACEHOLDER_DRAW = stub(lookup, forever, "onPlaceholderDraw",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 1);
        PLACEHOLDER_TICK = stub(lookup, forever, "onPlaceholderTick",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 0);
        PLACEHOLDER_PRESS = stub(lookup, forever, "onPlaceholderPress",
                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), 1);
        LOG = stub(lookup, forever, "onLog",
                MethodType.methodType(void.class, MemorySegment.class, int.class, MemorySegment.class, MemorySegment.class),
                FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS, ADDRESS), 0);
    }

    private Callbacks() {}

    private static MemorySegment stub(MethodHandles.Lookup lookup, Arena arena, String method, MethodType type,
                                      FunctionDescriptor descriptor, long failureValue) {
        try {
            MethodHandle target = lookup.findStatic(Callbacks.class, method, type);
            return Native.LINKER.upcallStub(Native.guarded(target, failureValue), descriptor, arena);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // ---- native callbacks (UI thread) ----

    /** Returns {@code G_SOURCE_REMOVE} (0). */
    private static int onIdle(MemorySegment data) {
        LinuxApplication app = Registry.get(data.address(), LinuxApplication.class);
        if (app != null) {
            app.drain();
        }
        return 0;
    }

    private static void onDbusMethodCall(MemorySegment connection, MemorySegment sender, MemorySegment path, MemorySegment interfaceName,
                                         MemorySegment method, MemorySegment parameters, MemorySegment invocation, MemorySegment data) {
        GtkTray tray = Registry.get(data.address(), GtkTray.class);
        if (tray != null) {
            tray.onMethodCall(Gtk.readUtf8(interfaceName), Gtk.readUtf8(method), parameters, invocation);
        } else {
            GtkTray.fail(invocation, "org.freedesktop.DBus.Error.UnknownObject", "the tray icon has been removed");
        }
    }

    private static MemorySegment onDbusGetProperty(MemorySegment connection, MemorySegment sender, MemorySegment path,
                                                   MemorySegment interfaceName, MemorySegment property, MemorySegment error,
                                                   MemorySegment data) {
        GtkTray tray = Registry.get(data.address(), GtkTray.class);
        return tray == null ? MemorySegment.NULL : tray.onGetProperty(Gtk.readUtf8(interfaceName), Gtk.readUtf8(property));
    }

    private static void onNotifySignal(MemorySegment connection, MemorySegment sender, MemorySegment path,
                                       MemorySegment interfaceName, MemorySegment signal, MemorySegment parameters,
                                       MemorySegment data) {
        LinuxApplication app = Registry.get(data.address(), LinuxApplication.class);
        if (app != null) {
            app.onNotificationSignal(Gtk.readUtf8(signal), parameters);
        }
    }

    private static void onDestroy(MemorySegment widget, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDestroyed();
        }
    }

    /** GdkEventWindowState on 64-bit: type(4) pad(4) window(8) send_event(1) pad(3) changed_mask(4) new_window_state(4). */
    private static final int GDK_WINDOW_STATE_MAXIMIZED = 1 << 2;
    private static final int GDK_WINDOW_STATE_ICONIFIED = 1 << 1;
    private static final int GDK_WINDOW_STATE_FULLSCREEN = 1 << 4;
    private static final int GDK_WINDOW_STATE_FOCUSED = 1 << 7;

    private static int onWindowState(MemorySegment widget, MemorySegment event, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            MemorySegment state = event.reinterpret(28);
            int changed = state.get(JAVA_INT, 20);
            int now = state.get(JAVA_INT, 24);
            if ((changed & GDK_WINDOW_STATE_MAXIMIZED) != 0) {
                window.onMaximizedChanged((now & GDK_WINDOW_STATE_MAXIMIZED) != 0);
            }
            if ((changed & GDK_WINDOW_STATE_FULLSCREEN) != 0) {
                window.onFullscreenChanged((now & GDK_WINDOW_STATE_FULLSCREEN) != 0);
            }
            if ((changed & GDK_WINDOW_STATE_ICONIFIED) != 0) {
                window.onIconifiedChanged((now & GDK_WINDOW_STATE_ICONIFIED) != 0);
            }
            if ((changed & GDK_WINDOW_STATE_FOCUSED) != 0) {
                window.onFocusedChanged((now & GDK_WINDOW_STATE_FOCUSED) != 0, (now & GDK_WINDOW_STATE_ICONIFIED) != 0);
            }
        }
        return 0; // FALSE: let GTK handle the event too
    }

    private static int onDeleteEvent(MemorySegment widget, MemorySegment event, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        return window != null && window.onDeleteEvent() ? 1 : 0;
    }

    private static void onScriptMessage(MemorySegment contentManager, MemorySegment javascriptResult, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onScriptMessage(Gtk.scriptMessageText(javascriptResult));
        }
    }

    private static void onWebViewClose(MemorySegment webView, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.requestClose();
        }
    }

    private static int onContextMenu(MemorySegment webView, MemorySegment menu, MemorySegment event, MemorySegment hit,
                                     MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        return window == null || window.onContextMenu(event, hit) ? 1 : 0;
    }

    private static int onDecidePolicy(MemorySegment webView, MemorySegment decision, int type, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        return window != null && window.onDecidePolicy(decision, type) ? 1 : 0;
    }

    private static int onPermissionRequest(MemorySegment webView, MemorySegment request, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        return window != null && window.onPermissionRequest(request) ? 1 : 0;
    }

    private static void onLoadChanged(MemorySegment webView, int event, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onLoadChanged(event);
        }
    }

    private static int onLoadFailed(MemorySegment webView, int event, MemorySegment uri, MemorySegment error, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onLoadFailed(Gtk.readUtf8(uri), error);
        }
        return 0;
    }

    private static void onProcessTerminated(MemorySegment webView, int reason, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onProcessTerminated(reason);
        }
    }

    private static void onDownloadStarted(MemorySegment context, MemorySegment download, MemorySegment data) {
        LinuxApplication app = Registry.get(data.address(), LinuxApplication.class);
        if (app != null) {
            app.onDownloadStarted(download);
        }
    }

    private static int onDecideDestination(MemorySegment download, MemorySegment suggestedName, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window == null) {
            GtkPageEvents.cancel(download); // its window is gone, and nobody else may choose a file for it
            return 1;
        }
        return window.onDecideDestination(download, Gtk.readUtf8(suggestedName)) ? 1 : 0;
    }

    private static void onUriSchemeRequest(MemorySegment request, MemorySegment data) {
        LinuxApplication app = Registry.get(data.address(), LinuxApplication.class);
        if (app != null) {
            app.onSchemeRequest(request);
        }
    }

    private static void onClipboardGet(MemorySegment clipboard, MemorySegment selectionData, int info, MemorySegment data) {
        LinuxClipboard.provide(data.address(), selectionData, info);
    }

    private static void onClipboardClear(MemorySegment clipboard, MemorySegment data) {
        LinuxClipboard.cleared(data.address());
    }

    private static void onClipboardOwnerChange(MemorySegment clipboard, MemorySegment event, MemorySegment data) {
        LinuxClipboard board = Registry.get(data.address(), LinuxClipboard.class);
        if (board != null) {
            board.onOwnerChange();
        }
    }

    private static void onDragDataReceived(MemorySegment widget, MemorySegment context, int x, int y, MemorySegment selection,
                                           int info, int time, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDragDataReceived(context, selection);
        }
    }

    private static int onDragDrop(MemorySegment widget, MemorySegment context, int x, int y, int time, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDragDrop(context);
        }
        return 0; // FALSE: WebKit handles the drop too
    }

    private static void onDragDataGet(MemorySegment widget, MemorySegment context, MemorySegment selection, int info, int time,
                                      MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDragDataGet(selection);
        }
    }

    private static void onDragEnd(MemorySegment widget, MemorySegment context, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDragEnd();
        }
    }

    private static int onDragFailed(MemorySegment widget, MemorySegment context, int result, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDragFailed();
        }
        return 0; // FALSE: GTK shows its usual "snap back"
    }

    private static int onDamage(MemorySegment widget, MemorySegment event, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onDamage(event);
        }
        return 0; // FALSE: GTK carries on
    }

    private static int onPlaceholderDraw(MemorySegment area, MemorySegment cr, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onPlaceholderDraw(cr);
        }
        return 1; // TRUE: drawn
    }

    private static int onPlaceholderTick(MemorySegment area, MemorySegment frameClock, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        return window != null && window.onPlaceholderTick() ? 1 : 0; // G_SOURCE_CONTINUE : G_SOURCE_REMOVE
    }

    private static int onPlaceholderPress(MemorySegment area, MemorySegment event, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        if (window != null) {
            window.onPlaceholderPress(event);
        }
        return 1; // TRUE: nothing else gets the press
    }

    private static int onShowOptionMenu(MemorySegment webView, MemorySegment menu, MemorySegment event, MemorySegment rectangle, MemorySegment data) {
        LinuxWindow window = Registry.get(data.address(), LinuxWindow.class);
        return window != null && window.onShowOptionMenu(menu, rectangle) ? 1 : 0;
    }

    private static void onLog(MemorySegment domain, int level, MemorySegment message, MemorySegment data) {
        if (!Gtk.isKnownNoise(Gtk.readUtf8(message))) {
            Gtk.logDefault(domain, level, message);
        }
    }

    private static void onEvalDone(MemorySegment source, MemorySegment result, MemorySegment data) {
        LinuxApplication.PendingEval pending = Registry.take(data.address(), LinuxApplication.PendingEval.class);
        String json = null;
        RuntimeException failure = null;
        try {
            json = Gtk.evaluateJavascriptFinish(source, result); // always finish, to free GLib's objects
        } catch (RuntimeException e) {
            failure = e;
        }
        if (pending == null) {
            return;
        }
        if (failure != null) {
            pending.future().completeExceptionally(new JoltException("Script execution failed: " + failure.getMessage(), failure));
        } else {
            pending.future().complete(json);
        }
    }
}
