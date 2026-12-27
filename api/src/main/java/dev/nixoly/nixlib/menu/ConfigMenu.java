package dev.nixoly.nixlib.menu;

import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ConfigMenu {

    private final String id;
    private final String title;
    private final int rows;
    private final Requirements openRequirement;
    private final List<ActionLine> openActions;
    private final List<ActionLine> closeActions;
    private final long updateTicks;
    private final long clickCooldownMillis;
    private final List<MenuItem> items;
    private final Content content;
    private final MenuRegistry registry;

    private ConfigMenu(String id, Map<?, ?> root, MenuRegistry registry) {
        this.id = id;
        this.registry = registry;
        this.title = root.get("title") == null ? "" : String.valueOf(root.get("title"));
        this.rows = integer(root.get("rows"), 3);
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("rows must be between 1 and 6, got " + rows);
        }
        RequirementRegistry requirements = registry.requirements();
        this.openRequirement = Requirements.parse(first(root, "open-requirement", "open-requirements"), requirements);
        this.openActions = ActionLine.parseAll(strings(first(root, "open-actions", "open-commands")));
        this.closeActions = ActionLine.parseAll(strings(first(root, "close-actions", "close-commands")));
        this.updateTicks = Math.max(0, integer(root.get("update-interval"), 0));
        this.clickCooldownMillis = Math.max(0, integer(root.get("click-cooldown"), 150));
        List<MenuItem> parsed = new ArrayList<>();
        if (root.get("items") instanceof Map<?, ?> section) {
            for (Map.Entry<?, ?> entry : section.entrySet()) {
                if (!(entry.getValue() instanceof Map<?, ?> item)) {
                    throw new IllegalArgumentException("item '" + entry.getKey() + "' must be a section");
                }
                parsed.add(MenuItem.parse(String.valueOf(entry.getKey()), item, rows * 9, requirements));
            }
        }
        parsed.sort(Comparator.comparingInt(MenuItem::priority));
        this.items = List.copyOf(parsed);
        this.content = root.get("content") instanceof Map<?, ?> section ? Content.parse(section, rows * 9, requirements) : null;
    }

    static ConfigMenu parse(String id, Map<?, ?> root, MenuRegistry registry) {
        return new ConfigMenu(id, root, registry);
    }

    public String id() {
        return id;
    }

    public int rows() {
        return rows;
    }

    public boolean open(Player player) {
        return open(player, Map.of());
    }

    public boolean open(Player player, Map<String, String> args) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("player", player.getName());
        values.putAll(Map.copyOf(args));
        values.put("player", player.getName());
        MenuView view = new MenuView(this, player, values);
        ActionContext context = ActionContext.of(player, view.placeholders());
        if (!openRequirement.apply(context, registry.actions())) {
            return false;
        }
        view.render();
        view.open(player, 0);
        registry.actions().runParsed(openActions, ActionContext.of(player, view.placeholders()));
        return true;
    }

    String title() {
        return title;
    }

    List<ActionLine> closeActions() {
        return closeActions;
    }

    long clickCooldownMillis() {
        return clickCooldownMillis;
    }

    long updateTicks() {
        return updateTicks;
    }

    List<MenuItem> items() {
        return items;
    }

    Content content() {
        return content;
    }

    MenuRegistry registry() {
        return registry;
    }

    static int[] slots(Object raw, int size) {
        List<Integer> out = new ArrayList<>();
        List<?> parts = raw instanceof List<?> list ? list : List.of(raw);
        for (Object part : parts) {
            for (String piece : String.valueOf(part).split(",")) {
                String text = piece.trim();
                if (text.isEmpty()) {
                    continue;
                }
                int dash = text.indexOf('-', 1);
                int from = Integer.parseInt(dash < 0 ? text : text.substring(0, dash).trim());
                int to = dash < 0 ? from : Integer.parseInt(text.substring(dash + 1).trim());
                for (int slot = Math.min(from, to); slot <= Math.max(from, to); slot++) {
                    if (slot < 0 || slot >= size) {
                        throw new IllegalArgumentException("slot " + slot + " is outside the menu (size " + size + ")");
                    }
                    out.add(slot);
                }
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    static Object first(Map<?, ?> section, String... keys) {
        for (String key : keys) {
            Object value = section.get(key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    static List<String> strings(Object raw) {
        if (raw instanceof List<?> list) {
            List<String> out = new ArrayList<>(list.size());
            list.forEach(line -> out.add(String.valueOf(line)));
            return List.copyOf(out);
        }
        return raw == null ? List.of() : List.of(String.valueOf(raw));
    }

    static int integer(Object raw, int fallback) {
        return raw == null ? fallback : Integer.parseInt(String.valueOf(raw).trim());
    }

    static Map<String, Object> itemSection(Map<?, ?> section) {
        Map<String, Object> out = new LinkedHashMap<>();
        section.forEach((key, value) -> out.put(String.valueOf(key), value));
        return out;
    }

    record MenuItem(String key, int[] slots, int priority, Map<String, Object> item, Requirements view,
                    Requirements click, ClickActions actions, boolean update) {

        static MenuItem parse(String key, Map<?, ?> section, int size, RequirementRegistry requirements) {
            Object slotSpec = first(section, "slots", "slot");
            if (slotSpec == null) {
                throw new IllegalArgumentException("item '" + key + "' has no slot");
            }
            return new MenuItem(key, ConfigMenu.slots(slotSpec, size), integer(section.get("priority"), 0), itemSection(section),
                    Requirements.parse(first(section, "view-requirement", "view-requirements"), requirements),
                    Requirements.parse(first(section, "click-requirement", "click-requirements"), requirements),
                    ConfigMenu.actions(section), Boolean.parseBoolean(String.valueOf(section.get("update"))));
        }
    }

    record Content(String provider, int[] slots, Map<String, Object> item, ClickActions actions,
                   int previousSlot, Map<String, Object> previous, int nextSlot, Map<String, Object> next) {

        static Content parse(Map<?, ?> section, int size, RequirementRegistry requirements) {
            Object provider = section.get("provider");
            if (provider == null) {
                throw new IllegalArgumentException("content needs a provider");
            }
            if (!(section.get("item") instanceof Map<?, ?> item)) {
                throw new IllegalArgumentException("content needs an item section");
            }
            Map<String, Object> previous = section.get("previous-page") instanceof Map<?, ?> p ? itemSection(p) : null;
            Map<String, Object> next = section.get("next-page") instanceof Map<?, ?> n ? itemSection(n) : null;
            int previousSlot = previous == null ? -1 : integer(previous.get("slot"), -1);
            int nextSlot = next == null ? -1 : integer(next.get("slot"), -1);
            return new Content(String.valueOf(provider), ConfigMenu.slots(section.get("slots"), size), itemSection(item), ConfigMenu.actions(item),
                    previousSlot, previous, nextSlot, next);
        }

        void reserve(boolean[] taken) {
            for (int slot : slots) {
                taken[slot] = true;
            }
            if (previousSlot >= 0) {
                taken[previousSlot] = true;
            }
            if (nextSlot >= 0) {
                taken[nextSlot] = true;
            }
        }
    }

    static ClickActions actions(Map<?, ?> section) {
        Object raw = section.get("actions");
        if (raw instanceof List<?>) {
            return ClickActions.parse(Map.of("all", raw));
        }
        return ClickActions.parse(raw instanceof Map<?, ?> ? raw : section.get("click-actions"));
    }
}
