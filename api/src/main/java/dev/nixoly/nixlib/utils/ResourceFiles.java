package dev.nixoly.nixlib.utils;

import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public final class ResourceFiles {

    private ResourceFiles() {
    }

    public static List<String> list(Plugin plugin, String folder) {
        return list(plugin.getClass(), folder);
    }

    public static List<String> list(Class<?> anchor, String folder) {
        String trimmed = trim(folder);
        Set<String> names = new TreeSet<>();
        Path jar = codeSource(anchor);
        if (jar != null && Files.isRegularFile(jar)) {
            try (JarFile file = new JarFile(jar.toFile())) {
                collect(file, trimmed, names);
            } catch (IOException e) {
                throw new UncheckedIOException("failed to read " + jar, e);
            }
        }
        if (names.isEmpty()) {
            fromClassLoader(anchor.getClassLoader(), trimmed, names);
        }
        return List.copyOf(names);
    }

    private static void fromClassLoader(ClassLoader loader, String folder, Set<String> names) {
        URL url = loader == null ? null : loader.getResource(folder);
        if (url == null) {
            return;
        }
        try {
            if ("file".equals(url.getProtocol())) {
                Path dir = Path.of(url.toURI());
                try (Stream<Path> files = Files.list(dir)) {
                    files.filter(Files::isRegularFile).forEach(p -> names.add(p.getFileName().toString()));
                }
            } else if ("jar".equals(url.getProtocol()) && url.openConnection() instanceof JarURLConnection connection) {
                connection.setUseCaches(false);
                try (JarFile file = connection.getJarFile()) {
                    collect(file, folder, names);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list " + url, e);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("bad resource url " + url, e);
        }
    }

    private static void collect(JarFile file, String folder, Set<String> names) {
        String prefix = folder + "/";
        Enumeration<JarEntry> entries = file.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            if (entry.isDirectory() || !name.startsWith(prefix)) {
                continue;
            }
            String rest = name.substring(prefix.length());
            if (!rest.isEmpty() && rest.indexOf('/') < 0) {
                names.add(rest);
            }
        }
    }

    private static Path codeSource(Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            return Path.of(source.getLocation().toURI());
        } catch (URISyntaxException | IllegalArgumentException | SecurityException e) {
            return null;
        }
    }

    private static String trim(String folder) {
        String out = folder.replace('\\', '/');
        while (out.startsWith("/")) {
            out = out.substring(1);
        }
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("folder must not be empty");
        }
        return out;
    }
}
