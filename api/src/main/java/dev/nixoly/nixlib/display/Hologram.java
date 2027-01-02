package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.scheduler.Scheduler;
import dev.nixoly.nixlib.utils.ColorUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class Hologram implements AutoCloseable {

    private static final Set<Hologram> ALL = ConcurrentHashMap.newKeySet();
    private static final Map<ChunkRef, Set<Hologram>> BY_CHUNK = new ConcurrentHashMap<>();
    private static final Map<UUID, Hologram> BY_CLICK_BOX = new ConcurrentHashMap<>();
    private static final List<Subscription> LISTENERS = new ArrayList<>();
    private static final long VIEWER_CHECK_TICKS = 10L;
    private static NixLib owner;

    private final HologramStyle style;
    private final Consumer<Player> onClick;
    private final Set<UUID> viewers;
    private final boolean supported;
    private List<HologramLine> lines;
    private Location base;
    private ChunkRef indexed;
    private HologramEntities entities;
    private UUID clickBox;
    private boolean closed;

    private Hologram(Builder builder) {
        this.base = builder.base;
        this.lines = List.copyOf(builder.lines);
        this.onClick = builder.onClick;
        this.viewers = builder.viewers;
        this.style = new HologramStyle(builder.scale, builder.viewDistance, builder.shadow, builder.seeThrough, builder.background);
        this.supported = NixLib.get().capabilities().supportsTextDisplays();
    }

    public static Builder at(Location location) {
        return new Builder(location);
    }

    public static void removeAll() {
        List.copyOf(ALL).forEach(Hologram::close);
    }

    public synchronized List<HologramLine> lines() {
        return lines;
    }

    public synchronized Location location() {
        return base.clone();
    }

    public synchronized boolean isDisplayed() {
        return entities != null && entities.valid();
    }

    public void line(int index, String text) {
        line(index, HologramLine.text(ColorUtils.translate(text)));
    }

    public synchronized void line(int index, HologramLine line) {
        List<HologramLine> next = new ArrayList<>(lines);
        next.set(index, line);
        lines(next);
    }

    public void text(List<Component> text) {
        lines(text.stream().map(HologramLine::text).toList());
    }

    public void lines(List<HologramLine> next) {
        synchronized (this) {
            if (closed || next.equals(lines)) {
                return;
            }
            lines = List.copyOf(next);
        }
        onRegion(this::redraw);
    }

    public void moveTo(Location target) {
        requireWorld(target);
        Location from;
        synchronized (this) {
            if (closed) {
                return;
            }
            from = base;
            unindex();
            base = target.clone();
            index();
        }
        if (!from.isWorldLoaded()) {
            onRegion(this::respawn);
            return;
        }
        onRegion(from, () -> {
            if (!moveEntities()) {
                onRegion(() -> {
                    if (!moveEntities()) {
                        respawn();
                    }
                });
            }
        });
    }

    public void showTo(Player player) {
        requirePersonal();
        if (viewers.add(player.getUniqueId())) {
            viewersChanged();
        }
    }

    public void hideFrom(Player player) {
        requirePersonal();
        if (viewers.remove(player.getUniqueId())) {
            viewersChanged();
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            unindex();
            forgetClickBox();
        }
        ALL.remove(this);
        onRegion(this::despawn);
    }

    private void start() {
        if (!supported) {
            return;
        }
        listen();
        ALL.add(this);
        synchronized (this) {
            index();
        }
        onRegion(this::spawn);
    }

    private synchronized void spawn() {
        if (closed) {
            return;
        }
        if (entities != null && entities.valid()) {
            showToViewers();
            return;
        }
        Scheduler scheduler = NixLib.get().scheduler();
        if (!scheduler.owns(base)) {
            onRegion(this::spawn);
            return;
        }
        if (!base.getWorld().isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)) {
            return;
        }
        despawn();
        entities = new HologramEntities(base, lines, style, viewers != null, onClick != null);
        clickBox = entities.clickBoxId();
        if (clickBox != null) {
            BY_CLICK_BOX.put(clickBox, this);
        }
        if (viewers != null) {
            showToViewers();
            if (scheduler.isRegionThreaded()) {
                entities.repeat(scheduler, this::showToViewers, VIEWER_CHECK_TICKS);
            }
        }
    }

    private synchronized void redraw() {
        if (!editable() || !entities.update(lines)) {
            respawn();
        }
    }

    private synchronized boolean moveEntities() {
        if (!editable()) {
            return false;
        }
        CompletableFuture<Void> moved = entities.moveTo(base);
        if (viewers != null) {
            moved.thenRun(this::viewersChanged);
        }
        return true;
    }

    private boolean editable() {
        return entities != null && entities.valid() && entities.ownedBy(NixLib.get().scheduler());
    }

    private synchronized void respawn() {
        despawn();
        spawn();
    }

    private void forgetClickBox() {
        if (clickBox != null) {
            BY_CLICK_BOX.remove(clickBox);
            clickBox = null;
        }
    }

    private synchronized void despawn() {
        forgetClickBox();
        if (entities != null) {
            entities.remove(NixLib.get().scheduler());
            entities = null;
        }
    }

    private void viewersChanged() {
        HologramEntities current;
        synchronized (this) {
            current = entities;
        }
        if (current != null) {
            current.onRegion(NixLib.get().scheduler(), this::showToViewers);
        }
    }

    private synchronized void showToViewers() {
        if (viewers != null && editable()) {
            entities.showOnlyTo(NixLib.get().scheduler(), viewers);
        }
    }

    private void onRegion(Runnable task) {
        onRegion(location(), task);
    }

    private void onRegion(Location at, Runnable task) {
        if (!supported || !at.isWorldLoaded()) {
            return;
        }
        Scheduler scheduler = NixLib.get().scheduler();
        boolean enabled = scheduler.plugin().isEnabled();
        if (scheduler.owns(at) && (enabled || !scheduler.isRegionThreaded())) {
            task.run();
        } else if (enabled) {
            scheduler.runAt(at, task);
        }
    }

    private void index() {
        indexed = ChunkRef.of(base);
        BY_CHUNK.computeIfAbsent(indexed, ref -> ConcurrentHashMap.newKeySet()).add(this);
    }

    private void unindex() {
        if (indexed == null) {
            return;
        }
        BY_CHUNK.computeIfPresent(indexed, (ref, here) -> {
            here.remove(this);
            return here.isEmpty() ? null : here;
        });
        indexed = null;
    }

    private synchronized Location within(World reloaded) {
        if (!base.isWorldLoaded()) {
            base.setWorld(reloaded);
        }
        return base.clone();
    }

    private void requirePersonal() {
        if (viewers == null) {
            throw new IllegalStateException("everyone sees this hologram; build it with onlyFor(...) to pick viewers");
        }
    }

    private static void requireWorld(Location location) {
        if (location.getWorld() == null) {
            throw new IllegalArgumentException("a hologram needs a location with a world");
        }
    }

    private static synchronized void listen() {
        NixLib lib = NixLib.get();
        if (owner == lib) {
            return;
        }
        LISTENERS.forEach(Subscription::close);
        LISTENERS.clear();
        owner = lib;
        lib.onShutdown(Hologram::removeAll);
        LISTENERS.add(Events.listen(ChunkLoadEvent.class).handler(Hologram::onChunkLoad));
        LISTENERS.add(Events.listen(PlayerJoinEvent.class).handler(event -> onJoin(event.getPlayer())));
        LISTENERS.add(Events.listen(PlayerInteractEntityEvent.class).handler(event -> {
            if (event.getHand() == EquipmentSlot.HAND && click(event.getPlayer(), event.getRightClicked())) {
                event.setCancelled(true);
            }
        }));
        LISTENERS.add(Events.listen(EntityDamageByEntityEvent.class).handler(event -> {
            if (event.getDamager() instanceof Player player && click(player, event.getEntity())) {
                event.setCancelled(true);
            }
        }));
    }

    private static void onChunkLoad(ChunkLoadEvent event) {
        if (BY_CHUNK.isEmpty()) {
            return;
        }
        Set<Hologram> here = BY_CHUNK.get(new ChunkRef(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ()));
        if (here != null) {
            for (Hologram hologram : here) {
                NixLib.get().scheduler().runAtLater(hologram.within(event.getWorld()), hologram::spawn, 1L);
            }
        }
    }

    private static void onJoin(Player player) {
        for (Hologram hologram : ALL) {
            if (hologram.viewers != null && hologram.viewers.contains(player.getUniqueId())) {
                hologram.viewersChanged();
            }
        }
    }

    private static boolean click(Player player, Entity target) {
        Hologram hologram = BY_CLICK_BOX.isEmpty() ? null : BY_CLICK_BOX.get(target.getUniqueId());
        if (hologram == null) {
            return false;
        }
        hologram.onClick.accept(player);
        return true;
    }

    private record ChunkRef(UUID world, int x, int z) {

        static ChunkRef of(Location location) {
            World world = location.getWorld();
            return new ChunkRef(world.getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
        }
    }

    public static final class Builder {

        private final Location base;
        private final List<HologramLine> lines = new ArrayList<>();
        private Consumer<Player> onClick;
        private Set<UUID> viewers;
        private float scale = 1F;
        private float viewDistance = 48F;
        private boolean shadow;
        private boolean seeThrough;
        private Color background;

        private Builder(Location location) {
            requireWorld(location);
            this.base = location.clone();
        }

        public Builder text(String... text) {
            for (String line : text) {
                text(ColorUtils.translate(line));
            }
            return this;
        }

        public Builder text(Component text) {
            lines.add(HologramLine.text(text));
            return this;
        }

        public Builder item(ItemStack item) {
            lines.add(HologramLine.item(item));
            return this;
        }

        public Builder scale(double scale) {
            if (!(scale > 0)) {
                throw new IllegalArgumentException("scale must be positive, got " + scale);
            }
            this.scale = (float) scale;
            return this;
        }

        public Builder viewDistance(double blocks) {
            if (!(blocks > 0)) {
                throw new IllegalArgumentException("view distance must be positive, got " + blocks);
            }
            this.viewDistance = (float) blocks;
            return this;
        }

        public Builder shadow() {
            this.shadow = true;
            return this;
        }

        public Builder seeThrough() {
            this.seeThrough = true;
            return this;
        }

        public Builder background(Color color) {
            this.background = Objects.requireNonNull(color, "color");
            return this;
        }

        public Builder onClick(Consumer<Player> handler) {
            this.onClick = Objects.requireNonNull(handler, "handler");
            return this;
        }

        public Builder onlyFor(Player... players) {
            if (viewers == null) {
                viewers = ConcurrentHashMap.newKeySet();
            }
            for (Player player : players) {
                viewers.add(player.getUniqueId());
            }
            return this;
        }

        public Hologram show() {
            Hologram hologram = new Hologram(this);
            hologram.start();
            return hologram;
        }
    }
}
