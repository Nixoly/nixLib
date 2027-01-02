package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.scheduler.Scheduler;
import dev.nixoly.nixlib.utils.ColorUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class HologramEntities {

    private static final float BLOCKS_PER_VIEW_RANGE = 64F;
    private static final double CHARACTER_WIDTH = 0.13;

    private final List<Entity> parts = new ArrayList<>();
    private final HologramStyle style;
    private List<HologramLayout.Part> layout;
    private final Set<UUID> shown = new HashSet<>();
    private Interaction clickBox;

    HologramEntities(Location base, List<HologramLine> lines, HologramStyle style, boolean personal, boolean clickable) {
        this.style = style;
        this.layout = HologramLayout.layout(lines, style.scale());
        World world = base.getWorld();
        for (HologramLayout.Part part : layout) {
            Location at = at(base, part.offset());
            if (part instanceof HologramLayout.TextPart text) {
                TextDisplay display = prepare(world.spawn(at, TextDisplay.class), personal);
                display.setLineWidth(Integer.MAX_VALUE);
                display.setShadowed(style.shadow());
                display.setSeeThrough(style.seeThrough());
                if (style.background() != null) {
                    display.setBackgroundColor(style.background());
                }
                display.text(text.text());
            } else if (part instanceof HologramLayout.ItemPart item) {
                ItemDisplay display = prepare(world.spawn(at, ItemDisplay.class), personal);
                display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
                display.setItemStack(item.item());
            }
        }
        if (clickable && !lines.isEmpty()) {
            clickBox = world.spawn(at(base, 0), Interaction.class);
            clickBox.setPersistent(false);
            clickBox.setVisibleByDefault(!personal);
            clickBox.setResponsive(true);
            sizeClickBox(lines);
            parts.add(clickBox);
        }
    }

    boolean valid() {
        for (Entity part : parts) {
            if (!part.isValid()) {
                return false;
            }
        }
        return true;
    }

    boolean ownedBy(Scheduler scheduler) {
        for (Entity part : parts) {
            if (!scheduler.owns(part)) {
                return false;
            }
        }
        return true;
    }

    void onRegion(Scheduler scheduler, Runnable task) {
        if (parts.isEmpty()) {
            return;
        }
        Entity first = parts.get(0);
        if (scheduler.owns(first)) {
            task.run();
        } else {
            scheduler.runFor(first, task);
        }
    }

    void repeat(Scheduler scheduler, Runnable task, long periodTicks) {
        if (!parts.isEmpty()) {
            scheduler.runForTimer(parts.get(0), running -> task.run(), periodTicks, periodTicks);
        }
    }

    boolean update(List<HologramLine> lines) {
        List<HologramLayout.Part> next = HologramLayout.layout(lines, style.scale());
        if (!sameShape(next)) {
            return false;
        }
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).equals(layout.get(i))) {
                continue;
            }
            if (next.get(i) instanceof HologramLayout.TextPart text) {
                ((TextDisplay) parts.get(i)).text(text.text());
            } else if (next.get(i) instanceof HologramLayout.ItemPart item) {
                ((ItemDisplay) parts.get(i)).setItemStack(item.item());
            }
        }
        layout = next;
        if (clickBox != null) {
            sizeClickBox(lines);
        }
        return true;
    }

    CompletableFuture<Void> moveTo(Location base) {
        CompletableFuture<?>[] moves = new CompletableFuture<?>[parts.size()];
        for (int i = 0; i < moves.length; i++) {
            double offset = i < layout.size() ? layout.get(i).offset() : 0;
            moves[i] = parts.get(i).teleportAsync(at(base, offset));
        }
        return CompletableFuture.allOf(moves);
    }

    void showOnlyTo(Scheduler scheduler, Set<UUID> viewers) {
        for (UUID id : List.copyOf(shown)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                shown.remove(id);
            } else if (!viewers.contains(id) && scheduler.owns(player)) {
                for (Entity part : parts) {
                    player.hideEntity(scheduler.plugin(), part);
                }
                shown.remove(id);
            }
        }
        for (UUID id : viewers) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !scheduler.owns(player)) {
                continue;
            }
            for (Entity part : parts) {
                if (!player.canSee(part)) {
                    player.showEntity(scheduler.plugin(), part);
                }
            }
            shown.add(id);
        }
    }

    UUID clickBoxId() {
        return clickBox == null ? null : clickBox.getUniqueId();
    }

    void remove(Scheduler scheduler) {
        for (Entity part : parts) {
            if (scheduler.owns(part)) {
                part.remove();
            } else {
                scheduler.runFor(part, part::remove);
            }
        }
    }

    private <T extends Display> T prepare(T display, boolean personal) {
        display.setPersistent(false);
        display.setVisibleByDefault(!personal);
        display.setBillboard(Display.Billboard.CENTER);
        display.setViewRange(style.viewDistance() / BLOCKS_PER_VIEW_RANGE);
        if (style.scale() != 1F) {
            display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                    new Vector3f(style.scale()), new Quaternionf()));
        }
        parts.add(display);
        return display;
    }

    private void sizeClickBox(List<HologramLine> lines) {
        int longest = 0;
        for (HologramLine line : lines) {
            if (line instanceof HologramLine.Text text) {
                longest = Math.max(longest, ColorUtils.stripColor(text.text()).length());
            }
        }
        clickBox.setInteractionWidth((float) Math.max(0.6, longest * CHARACTER_WIDTH) * style.scale());
        clickBox.setInteractionHeight((float) HologramLayout.height(lines, style.scale()));
    }

    private boolean sameShape(List<HologramLayout.Part> next) {
        if (next.size() != layout.size()) {
            return false;
        }
        for (int i = 0; i < next.size(); i++) {
            HologramLayout.Part a = next.get(i);
            HologramLayout.Part b = layout.get(i);
            if (a.getClass() != b.getClass() || a.offset() != b.offset()) {
                return false;
            }
        }
        return true;
    }

    private static Location at(Location base, double offset) {
        return new Location(base.getWorld(), base.getX(), base.getY() + offset, base.getZ());
    }
}
