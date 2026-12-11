package dev.nixoly.nixlib.menu;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.gui.ClickContext;
import dev.nixoly.nixlib.gui.GuiItem;
import dev.nixoly.nixlib.gui.PagedGui;
import dev.nixoly.nixlib.items.ConfigItem;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.ColorUtils;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

final class MenuView extends PagedGui {

    private final ConfigMenu menu;
    private final Player player;
    private final UnaryOperator<String> placeholders;
    private ScheduledTask updater;
    private ConfigMenu.MenuItem[] owners;

    MenuView(ConfigMenu menu, Player player, Map<String, String> args) {
        super(ColorUtils.translate(menu.registry().resolve(player, args, menu.title())), menu.rows());
        this.menu = menu;
        this.player = player;
        this.placeholders = text -> menu.registry().resolve(player, args, text);
        ConfigMenu.Content content = menu.content();
        contentSlots(content == null ? new int[0] : content.slots());
        clickCooldown(Duration.ofMillis(menu.clickCooldownMillis()));
        onOpen(event -> startUpdates());
        onClose(event -> {
            stopUpdates();
            menu.registry().actions().runAll(menu.closeActions(), ActionContext.of(player, placeholders));
        });
    }

    ConfigMenu menu() {
        return menu;
    }

    UnaryOperator<String> placeholders() {
        return placeholders;
    }

    void render() {
        Map<ConfigMenu.MenuItem, Boolean> visible = new IdentityHashMap<>();
        boolean[] taken = new boolean[size()];
        ConfigMenu.MenuItem[] owned = new ConfigMenu.MenuItem[size()];
        for (int slot : contentSlotsOrEmpty()) {
            taken[slot] = true;
        }
        for (ConfigMenu.MenuItem item : menu.items()) {
            for (int slot : item.slots()) {
                if (taken[slot]) {
                    continue;
                }
                boolean shown = visible.computeIfAbsent(item, i -> i.view().test(ActionContext.of(player, placeholders)));
                if (shown) {
                    taken[slot] = true;
                    owned[slot] = item;
                    setItem(slot, guiItem(item.item(), item.click(), item.actions(), placeholders));
                }
            }
        }
        for (int slot = 0; slot < taken.length; slot++) {
            if (!taken[slot]) {
                clear(slot);
            }
        }
        owners = owned;
        renderContent();
    }

    void update() {
        ConfigMenu.MenuItem[] current = owners;
        if (current == null) {
            return;
        }
        Map<ConfigMenu.MenuItem, GuiItem> rendered = new IdentityHashMap<>();
        for (int slot = 0; slot < current.length; slot++) {
            ConfigMenu.MenuItem item = current[slot];
            if (item != null && item.update()) {
                setItem(slot, rendered.computeIfAbsent(item, i -> guiItem(i.item(), i.click(), i.actions(), placeholders)));
            }
        }
    }

    private void renderContent() {
        ConfigMenu.Content content = menu.content();
        if (content == null) {
            return;
        }
        List<Map<String, String>> rows = menu.registry().content(content.provider(), player);
        List<GuiItem> entries = new ArrayList<>(rows.size());
        for (Map<String, String> row : rows) {
            UnaryOperator<String> entryText = text -> placeholders.apply(fill(text, row));
            entries.add(guiItem(content.item(), Requirements.none(), content.actions(), entryText));
        }
        entries(entries);
        if (content.previous() != null && content.next() != null) {
            pagination(content.previousSlot(), ConfigItem.build(content.previous(), placeholders),
                    content.nextSlot(), ConfigItem.build(content.next(), placeholders));
        }
        refresh();
    }

    private int[] contentSlotsOrEmpty() {
        ConfigMenu.Content content = menu.content();
        if (content == null) {
            return new int[0];
        }
        int[] slots = content.slots();
        int extra = (content.previousSlot() >= 0 ? 1 : 0) + (content.nextSlot() >= 0 ? 1 : 0);
        int[] all = Arrays.copyOf(slots, slots.length + extra);
        int i = slots.length;
        if (content.previousSlot() >= 0) {
            all[i++] = content.previousSlot();
        }
        if (content.nextSlot() >= 0) {
            all[i] = content.nextSlot();
        }
        return all;
    }

    private GuiItem guiItem(Map<String, Object> section, Requirements click, ClickActions actions, UnaryOperator<String> text) {
        Consumer<ClickContext> handler = null;
        if (!actions.isEmpty() || !click.isEmpty()) {
            ActionRegistry registry = menu.registry().actions();
            handler = ctx -> {
                ActionContext context = ActionContext.of(ctx, text);
                if (click.apply(context, registry) && !context.halted()) {
                    actions.dispatch(registry, context);
                }
            };
        }
        return GuiItem.of(ConfigItem.build(section, text), handler);
    }

    private void startUpdates() {
        long ticks = menu.updateTicks();
        if (ticks <= 0 || updater != null || !NixLib.isBootstrapped()) {
            return;
        }
        updater = NixLib.get().scheduler().runForTimer(player, task -> {
            if (!isViewing(player)) {
                task.cancel();
                return;
            }
            update();
        }, ticks, ticks);
    }

    private void stopUpdates() {
        if (updater != null) {
            updater.cancel();
            updater = null;
        }
    }

    private static String fill(String text, Map<String, String> values) {
        if (text.indexOf('{') < 0) {
            return text;
        }
        String out = text;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            out = out.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return out;
    }
}
