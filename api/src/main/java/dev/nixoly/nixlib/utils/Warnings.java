package dev.nixoly.nixlib.utils;

import dev.nixoly.nixlib.NixLib;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class Warnings {

    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    private Warnings() {
    }

    public static boolean once(String key, String message) {
        if (!SEEN.add(key)) {
            return false;
        }
        NixLib.logger().warning(message);
        return true;
    }

    public static void forget() {
        SEEN.clear();
    }
}
