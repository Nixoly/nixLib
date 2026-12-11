package dev.nixoly.nixlib.data;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

final class ItemDataView {

    private static final MethodHandle VIEW;
    private static final MethodHandle GET;
    private static final MethodHandle HAS;

    static {
        MethodHandle view = null;
        MethodHandle get = null;
        MethodHandle has = null;
        try {
            Method accessor = ItemStack.class.getMethod("getPersistentDataContainer");
            Class<?> viewType = accessor.getReturnType();
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            view = lookup.unreflect(accessor).asType(MethodType.methodType(Object.class, ItemStack.class));
            get = lookup.findVirtual(viewType, "get",
                            MethodType.methodType(Object.class, NamespacedKey.class, PersistentDataType.class))
                    .asType(MethodType.methodType(Object.class, Object.class, NamespacedKey.class, PersistentDataType.class));
            has = lookup.findVirtual(viewType, "has",
                            MethodType.methodType(boolean.class, NamespacedKey.class, PersistentDataType.class))
                    .asType(MethodType.methodType(boolean.class, Object.class, NamespacedKey.class, PersistentDataType.class));
        } catch (NoSuchMethodException | IllegalAccessException e) {
            view = null;
        }
        VIEW = view;
        GET = view == null ? null : get;
        HAS = view == null ? null : has;
    }

    private ItemDataView() {
    }

    static boolean available() {
        return VIEW != null;
    }

    static Object get(ItemStack item, NamespacedKey key, PersistentDataType<?, ?> type) {
        try {
            return GET.invokeExact(VIEW.invokeExact(item), key, (PersistentDataType) type);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean has(ItemStack item, NamespacedKey key, PersistentDataType<?, ?> type) {
        try {
            return (boolean) HAS.invokeExact(VIEW.invokeExact(item), key, (PersistentDataType) type);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
