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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

public final class SharedBossBar implements AutoCloseable {

    private static final Set<SharedBossBar> ALL = ConcurrentHashMap.newKeySet();
    private static NixLib owner;

    private final Function<Player, Component> text;
    private final ToDoubleFunction<Player> progress;
    private final Predicate<Player> filter;
    private final long refreshTicks;
    private final Map<UUID, Shown> shown = new ConcurrentHashMap<>();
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
        RuntimeException failure = null;
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                if (scheduler.owns(player)) {
                    render(player);
                } else {
                    scheduler.runFor(player, () -> render(player));
                }
            } catch (RuntimeException e) {
                failure = e;
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        ALL.remove(this);
        if (task != null) {
            task.cancel();
        }
        shown.forEach((id, current) -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.hideBossBar(current.bar());
            }
        });
        shown.clear();
    }

    private synchronized void start() {
        closeOnShutdown();
        ALL.add(this);
        task = NixLib.get().scheduler().runGlobalTimer(this::refresh, 1L, refreshTicks);
    }

    private static synchronized void closeOnShutdown() {
        NixLib lib = NixLib.get();
        if (owner != lib) {
            owner = lib;
            lib.onShutdown(() -> List.copyOf(ALL).forEach(SharedBossBar::close));
        }
    }

    private void render(Player player) {
        UUID id = player.getUniqueId();
        if (closed || !player.isOnline() || !filter.test(player)) {
            Shown gone = shown.remove(id);
            if (gone != null) {
                player.hideBossBar(gone.bar());
            }
            return;
        }
        Component name = text.apply(player);
        double value = progress.applyAsDouble(player);
        float filled = value > 0D ? (float) Math.min(1D, value) : 0F;
        Shown current = shown.get(id);
        if (current != null && current.player() == player) {
            BossBar bar = current.bar();
            if (!bar.name().equals(name)) {
                bar.name(name);
            }
            bar.progress(filled).color(color).overlay(overlay);
            return;
        }
        BossBar bar = BossBar.bossBar(name, filled, color, overlay);
        shown.put(id, new Shown(player, bar));
        player.showBossBar(bar);
        if (closed) {
            shown.remove(id);
            player.hideBossBar(bar);
        }
    }

    private record Shown(Player player, BossBar bar) {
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
