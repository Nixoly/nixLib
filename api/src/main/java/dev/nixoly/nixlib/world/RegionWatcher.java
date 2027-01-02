package dev.nixoly.nixlib.world;

import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.Arrays;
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
    private final List<Subscription> subscriptions = new ArrayList<>(7);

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
        follow(PlayerMoveEvent.class);
        follow(PlayerTeleportEvent.class);
        subscriptions.add(Events.listen(PlayerJoinEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> refresh(event.getPlayer())));
        subscriptions.add(Events.listen(PlayerRespawnEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> move(event.getPlayer(), null, event.getRespawnLocation())));
        subscriptions.add(Events.listen(PlayerQuitEvent.class).priority(EventPriority.MONITOR)
                .handler(event -> leaveAll(event.getPlayer())));
        return this;
    }

    private <E extends PlayerMoveEvent> void follow(Class<E> type) {
        subscriptions.add(Events.listen(type).priority(EventPriority.HIGH).ignoreCancelled()
                .handler(event -> {
                    if (!mayMove(event.getPlayer(), event.getFrom(), event.getTo())) {
                        event.setCancelled(true);
                    }
                }));
        subscriptions.add(Events.listen(type).priority(EventPriority.MONITOR).ignoreCancelled()
                .handler(event -> moved(event.getPlayer(), event.getFrom(), event.getTo())));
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

    boolean move(Player player, Location from, Location to) {
        if (!mayMove(player, from, to)) {
            return false;
        }
        moved(player, from, to);
        return true;
    }

    @SuppressWarnings("unchecked")
    private boolean mayMove(Player player, Location from, Location to) {
        if (gates.isEmpty() || sameBlock(from, to)) {
            return true;
        }
        State state = states.computeIfAbsent(player.getUniqueId(), id -> new State());
        Object[] before = state.inside;
        for (Object value : regionsAt(to, state)) {
            if (!contains(before, value)) {
                for (BiPredicate<Player, T> gate : gates) {
                    if (!gate.test(player, (T) value)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private void moved(Player player, Location from, Location to) {
        if (sameBlock(from, to)) {
            return;
        }
        State state = states.computeIfAbsent(player.getUniqueId(), id -> new State());
        if (state.quitting) {
            return;
        }
        int move = ++state.moves;
        Object[] before = state.told;
        Object[] after = regionsAt(to, state);
        if (before == after) {
            return;
        }
        state.inside = after;
        for (Object value : before) {
            if (!contains(after, value)) {
                state.told = without(state.told, value);
                if (!tell(leave, player, value, state, move)) {
                    return;
                }
            }
        }
        for (Object value : after) {
            if (!contains(before, value)) {
                state.told = with(state.told, value);
                if (!tell(enter, player, value, state, move)) {
                    return;
                }
            }
        }
        state.told = after;
    }

    private void leaveAll(Player player) {
        State state = states.get(player.getUniqueId());
        if (state == null) {
            return;
        }
        state.quitting = true;
        state.inside = NONE;
        try {
            for (Object value : state.told) {
                tell(leave, player, value, state, state.moves);
            }
        } finally {
            states.remove(player.getUniqueId());
        }
    }

    @SuppressWarnings("unchecked")
    private boolean tell(List<BiConsumer<Player, T>> handlers, Player player, Object value, State state, int move) {
        for (BiConsumer<Player, T> handler : handlers) {
            handler.accept(player, (T) value);
            if (state.moves != move) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private Object[] regionsAt(Location at, State state) {
        List<Object> scratch = state.scratch;
        scratch.clear();
        index.forEach(at, (Consumer<T>) (Consumer<?>) state.collect);
        return same(state.inside, scratch) ? state.inside : scratch.toArray();
    }

    private static boolean sameBlock(Location from, Location to) {
        if (to == null || to.getWorld() == null) {
            return true;
        }
        return from != null && from.getWorld() == to.getWorld() && from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ();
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

    private static Object[] with(Object[] values, Object added) {
        Object[] next = Arrays.copyOf(values, values.length + 1);
        next[values.length] = added;
        return next;
    }

    private static Object[] without(Object[] values, Object gone) {
        return Arrays.stream(values).filter(value -> !value.equals(gone)).toArray();
    }

    private static final class State {
        final List<Object> scratch = new ArrayList<>(4);
        final Consumer<Object> collect = value -> {
            if (!scratch.contains(value)) {
                scratch.add(value);
            }
        };
        volatile Object[] inside = NONE;
        Object[] told = NONE;
        int moves;
        boolean quitting;
    }
}
