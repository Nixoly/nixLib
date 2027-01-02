package dev.nixoly.nixlib.items;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Method;
import java.util.Locale;

final class ItemMetaReflect {

    private static final Method SET_ITEM_MODEL = method("setItemModel", NamespacedKey.class);
    private static final Method SET_TOOLTIP_STYLE = method("setTooltipStyle", NamespacedKey.class);
    private static final Method SET_GLINT = method("setEnchantmentGlintOverride", Boolean.class);
    private static final Method SET_HIDE_TOOLTIP = method("setHideTooltip", boolean.class);
    private static final Method IS_HIDE_TOOLTIP = method("isHideTooltip");

    private ItemMetaReflect() {
    }

    static void itemModel(ItemMeta meta, String key) {
        NamespacedKey parsed = parseKey(key);
        if (parsed != null) {
            invoke(meta, SET_ITEM_MODEL, parsed);
        }
    }

    static void tooltipStyle(ItemMeta meta, String key) {
        NamespacedKey parsed = parseKey(key);
        if (parsed != null) {
            invoke(meta, SET_TOOLTIP_STYLE, parsed);
        }
    }

    static boolean glint(ItemMeta meta, boolean glint) {
        return invoke(meta, SET_GLINT, glint ? true : null);
    }

    static boolean hideTooltip(ItemMeta meta, boolean hide) {
        if (!invoke(meta, SET_HIDE_TOOLTIP, hide)) {
            return false;
        }
        if (IS_HIDE_TOOLTIP != null) {
            try {
                Object current = IS_HIDE_TOOLTIP.invoke(meta);
                if (current instanceof Boolean bool) {
                    return bool == hide;
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return true;
    }

    private static NamespacedKey parseKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        return NamespacedKey.fromString(key.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean invoke(ItemMeta meta, Method method, Object value) {
        if (method == null) {
            return false;
        }
        try {
            method.invoke(meta, value);
            return true;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private static Method method(String name, Class<?>... parameters) {
        try {
            return ItemMeta.class.getMethod(name, parameters);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
}
