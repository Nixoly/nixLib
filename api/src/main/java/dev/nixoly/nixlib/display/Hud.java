package dev.nixoly.nixlib.display;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.ChatUtils;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class Hud {

    static final int PERIOD_TICKS = 2;
    private static final int ACTION_BAR_RESEND_TICKS = 40;
    private static final float PROGRESS_STEP = 0.005F;

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();
    private static final Object TICKER_LOCK = new Object();
    private static NixLib owner;
    private static ScheduledTask ticker;
    private static long tick;

    private Hud() {
    }

    public static void actionBar(Player player, Component text, Duration duration) {
        actionBar(player, text, duration, 0);
    }

    public static boolean actionBar(Player player, Component text, Duration duration, int priority) {
        Objects.requireNonNull(text, "text");
        long ticks = toTicks(duration);
        if (ticks <= 0L) {
            clearActionBar(player);
            return false;
        }
        long now = currentTick();
        boolean[] accepted = new boolean[1];
        update(player.getUniqueId(), state -> {
            if (state.actionBar != null && priority < state.actionBarPriority && now < state.actionBarUntil) {
                return;
            }
            state.actionBar = text;
            state.actionBarPriority = priority;
            state.actionBarSentAt = now;
            state.actionBarUntil = now + ticks;
            accepted[0] = true;
        });
        if (accepted[0]) {
            player.sendActionBar(text);
        }
        return accepted[0];
    }

    public static void clearActionBar(Player player) {
        State state = STATES.get(player.getUniqueId());
        if (state == null) {
            return;
        }
        boolean showing;
        synchronized (state) {
            showing = state.actionBar != null;
            state.actionBar = null;
        }
        if (showing) {
            player.sendActionBar(Component.empty());
        }
    }

    public static BossBar bossBar(Player player, BossBar bar, Duration duration, boolean drain) {
        Objects.requireNonNull(bar, "bar");
        long ticks = toTicks(duration);
        if (ticks <= 0L) {
            throw new IllegalArgumentException("duration must be at least one tick");
        }
        if (drain) {
            bar.progress(1.0F);
        }
        player.showBossBar(bar);
        long now = currentTick();
        update(player.getUniqueId(), state -> {
            state.bars.removeIf(timed -> timed.bar == bar);
            state.bars.add(new TimedBar(bar, now, now + ticks, drain));
        });
        return bar;
    }

    public static void hideBossBar(Player player, BossBar bar) {
        State state = STATES.get(player.getUniqueId());
        if (state != null) {
            synchronized (state) {
                state.bars.removeIf(timed -> timed.bar == bar);
            }
        }
        player.hideBossBar(bar);
    }

    public static void title(Player player, Component title, Component subtitle, Duration fadeIn, Duration stay, Duration fadeOut) {
        player.showTitle(Title.title(title, subtitle, ChatUtils.titleTimes(fadeIn, stay, fadeOut)));
    }

    public static void title(Player player, Component title, Component subtitle) {
        player.showTitle(Title.title(title, subtitle));
    }

    public static void clear(UUID playerId) {
        State state = STATES.remove(playerId);
        if (state == null) {
            return;
        }
        List<TimedBar> bars;
        synchronized (state) {
            state.retired = true;
            bars = new ArrayList<>(state.bars);
            state.bars.clear();
            state.actionBar = null;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) {
            return;
        }
        for (TimedBar timed : bars) {
            player.hideBossBar(timed.bar);
        }
    }

    static int tracked() {
        return STATES.size();
    }

    static boolean ticking() {
        synchronized (TICKER_LOCK) {
            return ticker != null && !ticker.isCancelled();
        }
    }

    private static void update(UUID playerId, Consumer<State> change) {
        while (true) {
            State state = STATES.computeIfAbsent(playerId, id -> new State());
            synchronized (state) {
                if (!state.retired) {
                    change.accept(state);
                    break;
                }
            }
            STATES.remove(playerId, state);
        }
        ensureTicking();
    }

    private static void ensureTicking() {
        synchronized (TICKER_LOCK) {
            if (ticker != null && !ticker.isCancelled()) {
                return;
            }
            NixLib lib = NixLib.get();
            if (owner != lib) {
                owner = lib;
                lib.onShutdown(() -> STATES.keySet().forEach(Hud::clear));
            }
            ticker = lib.scheduler().runGlobalTimer(Hud::tickAll, PERIOD_TICKS, PERIOD_TICKS);
        }
    }

    private static long currentTick() {
        synchronized (TICKER_LOCK) {
            return tick;
        }
    }

    private static void tickAll() {
        long now;
        synchronized (TICKER_LOCK) {
            tick += PERIOD_TICKS;
            now = tick;
        }
        Iterator<Map.Entry<UUID, State>> it = STATES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, State> entry = it.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                it.remove();
                continue;
            }
            State state = entry.getValue();
            synchronized (state) {
                if (state.tick(player, now)) {
                    state.retired = true;
                    STATES.remove(entry.getKey(), state);
                }
            }
        }
        synchronized (TICKER_LOCK) {
            if (STATES.isEmpty() && ticker != null) {
                ticker.cancel();
                ticker = null;
            }
        }
    }

    private static long toTicks(Duration duration) {
        return duration.toMillis() / 50L;
    }

    private static final class State {
        Component actionBar;
        int actionBarPriority;
        long actionBarSentAt;
        long actionBarUntil;
        final List<TimedBar> bars = new ArrayList<>(2);
        boolean retired;

        boolean tick(Player player, long now) {
            if (actionBar != null) {
                if (now >= actionBarUntil) {
                    actionBar = null;
                } else if (now - actionBarSentAt >= ACTION_BAR_RESEND_TICKS) {
                    player.sendActionBar(actionBar);
                    actionBarSentAt = now;
                }
            }
            for (Iterator<TimedBar> it = bars.iterator(); it.hasNext(); ) {
                TimedBar timed = it.next();
                if (now >= timed.until) {
                    player.hideBossBar(timed.bar);
                    it.remove();
                } else if (timed.drain) {
                    float progress = (float) (timed.until - now) / (timed.until - timed.from);
                    if (Math.abs(timed.bar.progress() - progress) >= PROGRESS_STEP) {
                        timed.bar.progress(progress);
                    }
                }
            }
            return actionBar == null && bars.isEmpty();
        }
    }

    private record TimedBar(BossBar bar, long from, long until, boolean drain) {
    }
}
