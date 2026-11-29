package dev.nixoly.nixlib.serializers;

import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

public final class ItemStackSerializer {

    private static final int MAX_ARRAY_ITEMS = 1 << 16;
    private static final List<String> TRUSTED_PACKAGES = List.of(
            "java.lang.", "java.util.", "java.math.", "org.bukkit.", "com.google.common.collect.");

    static final ObjectInputFilter FILTER = info -> {
        if (info.depth() > 64 || info.references() > 500_000 || info.arrayLength() > 1_000_000) {
            return ObjectInputFilter.Status.REJECTED;
        }
        Class<?> type = info.serialClass();
        if (type == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        while (type.isArray()) {
            type = type.getComponentType();
        }
        if (type.isPrimitive() || ConfigurationSerializable.class.isAssignableFrom(type)) {
            return ObjectInputFilter.Status.ALLOWED;
        }
        String name = type.getName();
        for (String trusted : TRUSTED_PACKAGES) {
            if (name.startsWith(trusted)) {
                return ObjectInputFilter.Status.ALLOWED;
            }
        }
        return ObjectInputFilter.Status.REJECTED;
    };

    private ItemStackSerializer() {}

    public static String toBase64(ItemStack item) {
        if (item == null) return null;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(item);
            out.flush();
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("failed to serialize item", e);
        }
    }

    public static Optional<ItemStack> fromBase64(String data) {
        if (data == null || data.isBlank()) return Optional.empty();
        try (BukkitObjectInputStream in = open(data)) {
            return in.readObject() instanceof ItemStack item ? Optional.of(item) : Optional.empty();
        } catch (IOException | ClassNotFoundException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public static String toBase64Array(ItemStack[] items) {
        if (items == null) return null;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeInt(items.length);
            for (ItemStack i : items) out.writeObject(i);
            out.flush();
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("failed to serialize array", e);
        }
    }

    public static Optional<ItemStack[]> fromBase64Array(String data) {
        if (data == null || data.isBlank()) return Optional.empty();
        try (BukkitObjectInputStream in = open(data)) {
            int length = in.readInt();
            if (length < 0 || length > MAX_ARRAY_ITEMS) return Optional.empty();
            ItemStack[] out = new ItemStack[length];
            for (int i = 0; i < length; i++) {
                Object read = in.readObject();
                if (read != null && !(read instanceof ItemStack)) return Optional.empty();
                out[i] = (ItemStack) read;
            }
            return Optional.of(out);
        } catch (IOException | ClassNotFoundException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static BukkitObjectInputStream open(String data) throws IOException {
        BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(data.trim())));
        in.setObjectInputFilter(FILTER);
        return in;
    }
}
