package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.scheduler.Scheduler;
import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

public final class SharedBossBar implements AutoCloseable {

    private final Function<Player, Component> text;
    private final ToDoubleFunction<Player> progress;
    private final Predicate<Player> filter;
    private final long refreshTicks;
    private final Map<UUID, BossBar> shown = new ConcurrentHashMap<>();
    private volatile BossBar.Color color;
    private volatile BossBar.Overlay overlay;
    private volatile boolean closed;
    private ScheduledTask task;

    private SharedBossBar(Builder builder) {
        this.text = builder.text;
        this.progress = builder.progress;
        this.filter = builder.filter;
        this.color = builder.color;
        this.overlay = builder.overlay;
        this.refreshTicks = builder.refreshTicks;
    }

    public static Builder builder(Component text) {
        Objects.requireNonNull(text, "text");
        return builder(player -> text);
    }

    public static Builder builder(Function<Player, Component> text) {
        return new Builder(Objects.requireNonNull(text, "text"));
    }

    public void color(BossBar.Color color) {
        this.color = Objects.requireNonNull(color, "color");
    }

    public void overlay(BossBar.Overlay overlay) {
        this.overlay = Objects.requireNonNull(overlay, "overlay");
    }

    public Set<UUID> viewers() {
        return Set.copyOf(shown.keySet());
    }

    public void refresh() {
        if (closed) {
            return;
        }
        shown.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
        Scheduler scheduler = NixLib.get().scheduler();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (scheduler.owns(player)) {
                render(player);
            } else {
                scheduler.runFor(player, () -> render(player));
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (task != null) {
            task.cancel();
        }
        shown.forEach((id, bar) -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.hideBossBar(bar);
            }
        });
        shown.clear();
    }

    private synchronized void start() {
        task = NixLib.get().scheduler().runGlobalTimer(this::refresh, 1L, refreshTicks);
    }

    private void render(Player player) {
        UUID id = player.getUniqueId();
        if (closed || !player.isOnline() || !filter.test(player)) {
            BossBar gone = shown.remove(id);
            if (gone != null) {
                player.hideBossBar(gone);
            }
            return;
        }
        Component name = text.apply(player);
        float filled = (float) Math.max(0D, Math.min(1D, progress.applyAsDouble(player)));
        BossBar bar = shown.get(id);
        if (bar != null) {
            if (!bar.name().equals(name)) {
                bar.name(name);
            }
            bar.progress(filled).color(color).overlay(overlay);
            return;
        }
        bar = BossBar.bossBar(name, filled, color, overlay);
        shown.put(id, bar);
        player.showBossBar(bar);
        if (closed) {
            shown.remove(id);
            player.hideBossBar(bar);
        }
    }

    public static final class Builder {

        private final Function<Player, Component> text;
        private ToDoubleFunction<Player> progress = player -> 1D;
        private Predicate<Player> filter = player -> true;
        private BossBar.Color color = BossBar.Color.WHITE;
        private BossBar.Overlay overlay = BossBar.Overlay.PROGRESS;
        private long refreshTicks = 20L;

        private Builder(Function<Player, Component> text) {
            this.text = text;
        }

        public Builder progress(ToDoubleFunction<Player> progress) {
            this.progress = Objects.requireNonNull(progress, "progress");
            return this;
        }

        public Builder visibleTo(Predicate<Player> filter) {
            this.filter = Objects.requireNonNull(filter, "filter");
            return this;
        }

        public Builder color(BossBar.Color color) {
            this.color = Objects.requireNonNull(color, "color");
            return this;
        }

        public Builder overlay(BossBar.Overlay overlay) {
            this.overlay = Objects.requireNonNull(overlay, "overlay");
            return this;
        }

        public Builder refreshEvery(Duration interval) {
            this.refreshTicks = Math.max(1L, TimeUtils.toTicks(interval));
            return this;
        }

        public SharedBossBar start() {
            SharedBossBar bar = new SharedBossBar(this);
            bar.start();
            return bar;
        }
    }
}
