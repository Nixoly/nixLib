package dev.nixoly.nixlib.data;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataAdapterContext;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataHolder;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public final class PdcKey<T> {

    private static final PersistentDataType<byte[], UUID> UUID_TYPE = new UuidType();
    private static final PersistentDataType<Byte, Boolean> BOOLEAN_TYPE = new BooleanType();

    private final NamespacedKey key;
    private final PersistentDataType<?, T> type;

    private PdcKey(NamespacedKey key, PersistentDataType<?, T> type) {
        this.key = Objects.requireNonNull(key, "key");
        this.type = Objects.requireNonNull(type, "type");
    }

    public static <T> PdcKey<T> of(NamespacedKey key, PersistentDataType<?, T> type) {
        return new PdcKey<>(key, type);
    }

    public static PdcKey<String> string(Plugin plugin, String name) {
        return new PdcKey<>(new NamespacedKey(plugin, name), PersistentDataType.STRING);
    }

    public static PdcKey<Integer> integer(Plugin plugin, String name) {
        return new PdcKey<>(new NamespacedKey(plugin, name), PersistentDataType.INTEGER);
    }

    public static PdcKey<Long> longKey(Plugin plugin, String name) {
        return new PdcKey<>(new NamespacedKey(plugin, name), PersistentDataType.LONG);
    }

    public static PdcKey<Double> doubleKey(Plugin plugin, String name) {
        return new PdcKey<>(new NamespacedKey(plugin, name), PersistentDataType.DOUBLE);
    }

    public static PdcKey<Boolean> bool(Plugin plugin, String name) {
        return new PdcKey<>(new NamespacedKey(plugin, name), BOOLEAN_TYPE);
    }

    public static PdcKey<UUID> uuid(Plugin plugin, String name) {
        return new PdcKey<>(new NamespacedKey(plugin, name), UUID_TYPE);
    }

    public static <E extends Enum<E>> PdcKey<E> enumKey(Plugin plugin, String name, Class<E> enumType) {
        return new PdcKey<>(new NamespacedKey(plugin, name), new EnumType<>(enumType));
    }

    public NamespacedKey key() {
        return key;
    }

    public PersistentDataType<?, T> type() {
        return type;
    }

    public T get(PersistentDataContainer container) {
        try {
            return container.get(key, type);
        } catch (IllegalArgumentException wrongType) {
            return null;
        }
    }

    public T getOrDefault(PersistentDataContainer container, T fallback) {
        T value = get(container);
        return value == null ? fallback : value;
    }

    public boolean has(PersistentDataContainer container) {
        return container.has(key, type);
    }

    public void set(PersistentDataContainer container, T value) {
        if (value == null) {
            container.remove(key);
        } else {
            container.set(key, type, value);
        }
    }

    public void remove(PersistentDataContainer container) {
        container.remove(key);
    }

    public T get(PersistentDataHolder holder) {
        return get(holder.getPersistentDataContainer());
    }

    public T getOrDefault(PersistentDataHolder holder, T fallback) {
        return getOrDefault(holder.getPersistentDataContainer(), fallback);
    }

    public boolean has(PersistentDataHolder holder) {
        return has(holder.getPersistentDataContainer());
    }

    public void set(PersistentDataHolder holder, T value) {
        set(holder.getPersistentDataContainer(), value);
    }

    public void remove(PersistentDataHolder holder) {
        holder.getPersistentDataContainer().remove(key);
    }

    @SuppressWarnings("unchecked")
    public T get(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return null;
        }
        if (ItemDataView.available()) {
            try {
                return (T) ItemDataView.get(item, key, type);
            } catch (IllegalArgumentException wrongType) {
                return null;
            }
        }
        if (!item.hasItemMeta()) {
            return null;
        }
        return get(item.getItemMeta().getPersistentDataContainer());
    }

    public T getOrDefault(ItemStack item, T fallback) {
        T value = get(item);
        return value == null ? fallback : value;
    }

    public boolean has(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        if (ItemDataView.available()) {
            return ItemDataView.has(item, key, type);
        }
        return item.hasItemMeta() && has(item.getItemMeta().getPersistentDataContainer());
    }

    public boolean set(ItemStack item, T value) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        set(meta.getPersistentDataContainer(), value);
        return item.setItemMeta(meta);
    }

    public boolean remove(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer container = meta.getPersistentDataContainer();
        if (!container.has(key, type)) {
            return false;
        }
        container.remove(key);
        return item.setItemMeta(meta);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PdcKey<?> other && key.equals(other.key) && type.getComplexType() == other.type.getComplexType();
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }

    @Override
    public String toString() {
        return "PdcKey{" + key + " " + type.getComplexType().getSimpleName() + "}";
    }

    private static final class UuidType implements PersistentDataType<byte[], UUID> {

        @Override
        public Class<byte[]> getPrimitiveType() {
            return byte[].class;
        }

        @Override
        public Class<UUID> getComplexType() {
            return UUID.class;
        }

        @Override
        public byte[] toPrimitive(UUID complex, PersistentDataAdapterContext context) {
            return ByteBuffer.allocate(16)
                    .putLong(complex.getMostSignificantBits())
                    .putLong(complex.getLeastSignificantBits())
                    .array();
        }

        @Override
        public UUID fromPrimitive(byte[] primitive, PersistentDataAdapterContext context) {
            if (primitive.length != 16) {
                throw new IllegalArgumentException("UUID needs 16 bytes, got " + primitive.length);
            }
            ByteBuffer buffer = ByteBuffer.wrap(primitive);
            return new UUID(buffer.getLong(), buffer.getLong());
        }
    }

    private static final class BooleanType implements PersistentDataType<Byte, Boolean> {

        @Override
        public Class<Byte> getPrimitiveType() {
            return Byte.class;
        }

        @Override
        public Class<Boolean> getComplexType() {
            return Boolean.class;
        }

        @Override
        public Byte toPrimitive(Boolean complex, PersistentDataAdapterContext context) {
            return complex ? (byte) 1 : (byte) 0;
        }

        @Override
        public Boolean fromPrimitive(Byte primitive, PersistentDataAdapterContext context) {
            return primitive != 0;
        }
    }

    private static final class EnumType<E extends Enum<E>> implements PersistentDataType<String, E> {

        private final Class<E> enumType;

        EnumType(Class<E> enumType) {
            this.enumType = Objects.requireNonNull(enumType, "enumType");
        }

        @Override
        public Class<String> getPrimitiveType() {
            return String.class;
        }

        @Override
        public Class<E> getComplexType() {
            return enumType;
        }

        @Override
        public String toPrimitive(E complex, PersistentDataAdapterContext context) {
            return complex.name();
        }

        @Override
        public E fromPrimitive(String primitive, PersistentDataAdapterContext context) {
            E exact = constant(primitive);
            return exact != null ? exact : constant(primitive.toUpperCase(Locale.ROOT));
        }

        private E constant(String name) {
            try {
                return Enum.valueOf(enumType, name);
            } catch (IllegalArgumentException unknown) {
                return null;
            }
        }
    }
}
