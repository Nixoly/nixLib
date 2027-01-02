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
        if (startingOrStopping()) {
            return;
        }
        String caller = callerOutsideLibrary();
        String site = operation + "@" + caller;
        if (WARNED.add(site)) {
            NixLib.logger().log(Level.WARNING, operation + " ran on a server thread and blocked the tick (called from "
                    + caller + "). Use the async variant.");
        }
    }

    private static boolean startingOrStopping() {
        if (NixLib.isBootstrapped() && !NixLib.get().plugin().isEnabled()) {
            return true;
        }
        try {
            return Bukkit.getCurrentTick() <= 0;
        } catch (IllegalStateException noRegionTicksHere) {
            return true;
        } catch (NoSuchMethodError spigot) {
            return false;
        }
    }

    static void reset() {
        WARNED.clear();
        mode = Mode.WARN;
    }

    private static String callerOutsideLibrary() {
        return StackWalker.getInstance().walk(frames -> frames
                .dropWhile(frame -> frame.getClassName().startsWith(LIBRARY_PACKAGE))
                .findFirst()
                .map(frame -> frame.toStackTraceElement().toString())
                .orElse("the library"));
    }
}
