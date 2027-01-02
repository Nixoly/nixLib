package dev.nixoly.nixlib.items;

import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.Warnings;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public final class ItemMatcher implements Predicate<ItemStack> {

    private final Set<Material> materials;
    private final String nameEquals;
    private final String nameContains;
    private final String loreContains;
    private final Integer customModelData;
    private final String customItem;
    private final List<NamespacedKey> pdcKeys;
    private final Map<Enchantment, Integer> enchants;
    private final boolean needsMeta;
    private final boolean unreadable;

    private ItemMatcher(Builder builder) {
        this.materials = builder.materials.isEmpty() ? null : EnumSet.copyOf(builder.materials);
        this.nameEquals = lower(builder.nameEquals);
        this.nameContains = lower(builder.nameContains);
        this.loreContains = lower(builder.loreContains);
        this.customModelData = builder.customModelData;
        this.customItem = builder.customItem;
        this.pdcKeys = List.copyOf(builder.pdcKeys);
        this.enchants = Map.copyOf(builder.enchants);
        this.needsMeta = nameEquals != null || nameContains != null || loreContains != null
                || customModelData != null || !pdcKeys.isEmpty() || !enchants.isEmpty();
        this.unreadable = builder.unreadable || materials == null && builder.materialsGiven;
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public boolean test(ItemStack item) {
        if (unreadable || item == null || item.getType().isAir()) {
            return false;
        }
        if (materials != null && !materials.contains(item.getType())) {
            return false;
        }
        if (customItem != null) {
            CustomItem custom = CustomItems.of(item);
            if (custom == null || !custom.id().equals(customItem)) {
                return false;
            }
        }
        if (!needsMeta) {
            return true;
        }
        if (!item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (nameEquals != null || nameContains != null) {
            String name = meta.hasDisplayName() ? ColorUtils.stripColor(meta.displayName()).toLowerCase(Locale.ROOT) : "";
            if (nameEquals != null && !name.equals(nameEquals)) {
                return false;
            }
            if (nameContains != null && !name.contains(nameContains)) {
                return false;
            }
        }
        if (loreContains != null && !loreContains(meta)) {
            return false;
        }
        if (customModelData != null && (!meta.hasCustomModelData() || meta.getCustomModelData() != customModelData)) {
            return false;
        }
        if (!pdcKeys.isEmpty() && !meta.getPersistentDataContainer().getKeys().containsAll(pdcKeys)) {
            return false;
        }
        for (Map.Entry<Enchantment, Integer> entry : enchants.entrySet()) {
            if (meta.getEnchantLevel(entry.getKey()) < entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    public int count(Inventory inventory) {
        int total = 0;
        for (ItemStack stack : inventory.getContents()) {
            if (test(stack)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    public boolean has(Inventory inventory, int amount) {
        if (amount <= 0) {
            return true;
        }
        int found = 0;
        for (ItemStack stack : inventory.getContents()) {
            if (test(stack)) {
                found += stack.getAmount();
                if (found >= amount) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean take(Inventory inventory, int amount) {
        if (amount <= 0) {
            return true;
        }
        ItemStack[] contents = inventory.getContents();
        int[] matching = new int[contents.length];
        int matches = 0;
        int found = 0;
        for (int slot = 0; slot < contents.length && found < amount; slot++) {
            if (test(contents[slot])) {
                matching[matches++] = slot;
                found += contents[slot].getAmount();
            }
        }
        if (found < amount) {
            return false;
        }
        int left = amount;
        for (int i = 0; i < matches; i++) {
            int slot = matching[i];
            ItemStack stack = contents[slot];
            int used = Math.min(left, stack.getAmount());
            left -= used;
            if (used == stack.getAmount()) {
                inventory.setItem(slot, null);
            } else {
                stack.setAmount(stack.getAmount() - used);
                inventory.setItem(slot, stack);
            }
        }
        return true;
    }

    private boolean loreContains(ItemMeta meta) {
        if (!meta.hasLore()) {
            return false;
        }
        for (var line : Objects.requireNonNull(meta.lore())) {
            if (ColorUtils.stripColor(line).toLowerCase(Locale.ROOT).contains(loreContains)) {
                return true;
            }
        }
        return false;
    }

    private static String lower(String value) {
        return value == null ? null : ColorUtils.stripColor(ColorUtils.translate(value)).toLowerCase(Locale.ROOT);
    }

    public static final class Builder {

        private final Set<Material> materials = EnumSet.noneOf(Material.class);
        private final List<NamespacedKey> pdcKeys = new ArrayList<>();
        private final Map<Enchantment, Integer> enchants = new LinkedHashMap<>();
        private String nameEquals;
        private String nameContains;
        private String loreContains;
        private Integer customModelData;
        private String customItem;
        private boolean materialsGiven;
        private boolean unreadable;

        private Builder() {
        }

        public Builder material(Material... materials) {
            for (Material material : materials) {
                this.materials.add(Objects.requireNonNull(material, "material"));
            }
            return this;
        }

        public Builder materialPattern(String pattern) {
            materialsGiven = true;
            String upper = pattern.trim().toUpperCase(Locale.ROOT);
            if (upper.indexOf('*') < 0) {
                Material exact = Material.matchMaterial(upper);
                if (exact == null) {
                    Warnings.once("item-matcher:" + pattern, "Unknown material '" + pattern + "' in item matcher.");
                } else {
                    materials.add(exact);
                }
                return this;
            }
            String prefix = upper.substring(0, upper.indexOf('*'));
            String suffix = upper.substring(upper.lastIndexOf('*') + 1);
            boolean any = false;
            for (Material material : Material.values()) {
                String name = material.name();
                if (!material.name().startsWith("LEGACY_") && name.startsWith(prefix) && name.endsWith(suffix)
                        && name.length() >= prefix.length() + suffix.length()) {
                    materials.add(material);
                    any = true;
                }
            }
            if (!any) {
                Warnings.once("item-matcher:" + pattern, "Material pattern '" + pattern + "' matches nothing.");
            }
            return this;
        }

        public Builder nameEquals(String name) {
            this.nameEquals = name;
            return this;
        }

        public Builder nameContains(String text) {
            this.nameContains = text;
            return this;
        }

        public Builder loreContains(String text) {
            this.loreContains = text;
            return this;
        }

        public Builder customModelData(int data) {
            this.customModelData = data;
            return this;
        }

        public Builder customItem(String id) {
            this.customItem = id;
            return this;
        }

        public Builder pdcKey(NamespacedKey key) {
            pdcKeys.add(Objects.requireNonNull(key, "key"));
            return this;
        }

        public Builder enchant(Enchantment enchantment, int minLevel) {
            enchants.put(Objects.requireNonNull(enchantment, "enchantment"), Math.max(1, minLevel));
            return this;
        }

        public Builder config(Map<?, ?> section) {
            Object material = first(section, "material", "materials", "type");
            if (material instanceof List<?> list) {
                list.forEach(entry -> materialPattern(String.valueOf(entry)));
            } else if (material != null) {
                materialPattern(String.valueOf(material));
            }
            Object name = first(section, "name-equals", "name");
            if (name != null) {
                nameEquals(String.valueOf(name));
            }
            Object contains = section.get("name-contains");
            if (contains != null) {
                nameContains(String.valueOf(contains));
            }
            Object lore = section.get("lore-contains");
            if (lore != null) {
                loreContains(String.valueOf(lore));
            }
            Object model = first(section, "custom-model-data", "model-data");
            if (model != null) {
                customModelData = number(model);
                if (customModelData == null) {
                    reject("item-matcher-model:" + model, "'" + model + "' is not a model data number in item matcher.");
                }
            }
            Object custom = section.get("custom-item");
            if (custom != null) {
                customItem(String.valueOf(custom).trim());
            }
            Object pdc = section.get("pdc");
            if (pdc instanceof List<?> keys) {
                keys.forEach(key -> addPdc(String.valueOf(key)));
            } else if (pdc != null) {
                addPdc(String.valueOf(pdc));
            }
            Object enchant = first(section, "enchants", "enchant");
            if (enchant instanceof List<?> list) {
                list.forEach(entry -> addEnchant(String.valueOf(entry)));
            } else if (enchant != null) {
                addEnchant(String.valueOf(enchant));
            }
            return this;
        }

        public ItemMatcher build() {
            return new ItemMatcher(this);
        }

        private void addPdc(String raw) {
            NamespacedKey key = NamespacedKey.fromString(raw.trim().toLowerCase(Locale.ROOT));
            if (key == null) {
                reject("item-matcher-pdc:" + raw, "Invalid pdc key '" + raw + "' in item matcher.");
                return;
            }
            pdcKey(key);
        }

        @SuppressWarnings("deprecation")
        private void addEnchant(String raw) {
            String[] parts = raw.split(":", 2);
            Enchantment enchantment = Enchantment.getByKey(NamespacedKey.fromString(parts[0].trim().toLowerCase(Locale.ROOT)));
            Integer level = parts.length > 1 ? number(parts[1]) : Integer.valueOf(1);
            if (enchantment == null || level == null) {
                reject("item-matcher-enchant:" + raw, "Unknown enchantment '" + raw + "' in item matcher.");
                return;
            }
            enchant(enchantment, level);
        }

        private void reject(String key, String message) {
            unreadable = true;
            Warnings.once(key, message);
        }

        private static Integer number(Object raw) {
            try {
                return Integer.valueOf(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static Object first(Map<?, ?> section, String... keys) {
            for (String key : keys) {
                Object value = section.get(key);
                if (value != null) {
                    return value;
                }
            }
            return null;
        }
    }
}
