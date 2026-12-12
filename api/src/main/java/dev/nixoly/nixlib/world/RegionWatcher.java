package dev.nixoly.nixlib.world;

import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

public final class RegionWatcher<T> implements AutoCloseable {

    private static final Object[] NONE = new Object[0];

    private final RegionIndex<T> index;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final List<BiConsumer<Player, T>> enter = new ArrayList<>(2);
    private final List<BiConsumer<Player, T>> leave = new ArrayList<>(2);
    private final List<BiPredicate<Player, T>> gates = new ArrayList<>(1);
    private final List<Subscription> subscriptions = new ArrayList<>(4);

    private RegionWatcher(RegionIndex<T> index) {
        this.index = index;
    }

    public static <T> RegionWatcher<T> watch(RegionIndex<T> index) {
        return new RegionWatcher<>(Objects.requireNonNull(index, "index"));
    }

    public RegionWatcher<T> onEnter(BiConsumer<Player, T> handler) {
        enter.add(Objects.requireNonNull(handler, "handler"));
        return this;
    }

    public RegionWatcher<T> onLeave(BiConsumer<Player, T> handler) {
        leave.add(Objects.requireNonNull(handler, "handler"));
        return this;
    }

    public RegionWatcher<T> canEnter(BiPredicate<Player, T> gate) {
        gates.add(Objects.requireNonNull(gate, "gate"));
        return this;
    }

    public synchronized RegionWatcher<T> start() {
        if (!subscriptions.isEmpty()) {
            return this;
        }
        subscriptions.add(Events.listen(PlayerMoveEvent.class).priority(EventPriority.HIGH).ignoreCancelled()
                .handler(event -> {
                    if (!move(event.getPlayer(), event.getFrom(), event.getTo())) {
                        event.setCancelled(true);
                    }
                }));
        subscriptions.add(Events.listen(PlayerTeleportEvent.class).priority(EventPriority.HIGH).ignoreCancelled()
                .handler(event -> {
                    if (!move(event.getPlayer(), event.getFrom(), event.getTo())) {
                        event.setCancelled(true);
                    }
                }));
        subscriptions.add(Events.listen(PlayerJoinEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> move(event.getPlayer(), null, event.getPlayer().getLocation())));
        subscriptions.add(Events.listen(PlayerQuitEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> leaveAll(event.getPlayer())));
        return this;
    }

    @Override
    public synchronized void close() {
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        states.clear();
    }

    @SuppressWarnings("unchecked")
    public List<T> regionsOf(Player player) {
        State state = states.get(player.getUniqueId());
        if (state == null) {
            return List.of();
        }
        List<T> out = new ArrayList<>(state.inside.length);
        for (Object value : state.inside) {
            out.add((T) value);
        }
        return out;
    }

    public void refresh(Player player) {
        move(player, null, player.getLocation());
    }

    @SuppressWarnings("unchecked")
    boolean move(Player player, Location from, Location to) {
        if (to == null) {
            return true;
        }
        World world = to.getWorld();
        if (world == null) {
            return true;
        }
        int x = to.getBlockX();
        int y = to.getBlockY();
        int z = to.getBlockZ();
        if (from != null && from.getWorld() == world && from.getBlockX() == x && from.getBlockY() == y && from.getBlockZ() == z) {
            return true;
        }
        State state = states.computeIfAbsent(player.getUniqueId(), id -> new State());
        List<Object> scratch = state.scratch;
        scratch.clear();
        index.forEach(world.getName(), x, y, z, (Consumer<T>) (Consumer<?>) state.collect);
        Object[] before = state.inside;
        if (same(before, scratch)) {
            return true;
        }
        if (!gates.isEmpty()) {
            for (Object value : scratch) {
                if (!contains(before, value)) {
                    for (BiPredicate<Player, T> gate : gates) {
                        if (!gate.test(player, (T) value)) {
                            return false;
                        }
                    }
                }
            }
        }
        Object[] after = scratch.isEmpty() ? NONE : scratch.toArray();
        state.inside = after;
        for (Object value : before) {
            if (!contains(after, value)) {
                for (BiConsumer<Player, T> handler : leave) {
                    handler.accept(player, (T) value);
                }
            }
        }
        for (Object value : after) {
            if (!contains(before, value)) {
                for (BiConsumer<Player, T> handler : enter) {
                    handler.accept(player, (T) value);
                }
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    void leaveAll(Player player) {
        State state = states.remove(player.getUniqueId());
        if (state == null) {
            return;
        }
        for (Object value : state.inside) {
            for (BiConsumer<Player, T> handler : leave) {
                handler.accept(player, (T) value);
            }
        }
    }

    private static boolean same(Object[] before, List<Object> now) {
        if (before.length != now.size()) {
            return false;
        }
        for (int i = 0; i < before.length; i++) {
            if (!before[i].equals(now.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(Object[] values, Object value) {
        for (Object candidate : values) {
            if (candidate.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static final class State {
        final List<Object> scratch = new ArrayList<>(4);
        final Consumer<Object> collect = scratch::add;
        Object[] inside = NONE;
    }
}
