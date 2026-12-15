package dev.nixoly.nixlib.concurrent;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.utils.ReflectionUtils;
import org.bukkit.Bukkit;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class ThreadGuard {

    public enum Mode {
        OFF,
        WARN,
        THROW
    }

    private static final String LIBRARY_PACKAGE = NixLib.class.getPackageName() + ".";
    private static final boolean BUKKIT_PRESENT = ReflectionUtils.classExists("org.bukkit.Bukkit");
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
    private static volatile Mode mode = Mode.WARN;

    private ThreadGuard() {
    }

    public static void mode(Mode newMode) {
        mode = newMode == null ? Mode.WARN : newMode;
    }

    public static Mode mode() {
        return mode;
    }

    public static boolean onServerThread() {
        return BUKKIT_PRESENT && Bukkit.getServer() != null && Bukkit.isPrimaryThread();
    }

    public static void blocking(String operation) {
        Mode current = mode;
        if (current == Mode.OFF || !onServerThread()) {
            return;
        }
        if (current == Mode.THROW) {
            throw new IllegalStateException(operation + " blocks; call the async variant from a server thread");
        }
        StackTraceElement caller = callerOutsideLibrary();
        String site = operation + "@" + caller;
        if (WARNED.add(site)) {
            NixLib.logger().log(Level.WARNING, operation + " ran on a server thread and blocked the tick (called from "
                    + caller + "). Use the async variant.");
        }
    }

    static void reset() {
        WARNED.clear();
        mode = Mode.WARN;
    }

    private static StackTraceElement callerOutsideLibrary() {
        StackTraceElement[] trace = new Throwable().getStackTrace();
        for (StackTraceElement element : trace) {
            if (!element.getClassName().startsWith(LIBRARY_PACKAGE)) {
                return element;
            }
        }
        return trace.length > 0 ? trace[trace.length - 1] : null;
    }
}
