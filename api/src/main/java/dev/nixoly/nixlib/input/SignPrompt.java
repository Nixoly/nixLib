package dev.nixoly.nixlib.input;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.ColorUtils;
import dev.nixoly.nixlib.utils.ReflectionUtils;
import dev.nixoly.nixlib.utils.TimeUtils;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class SignPrompt {

    private static final Method OPEN_VIRTUAL_SIGN;
    private static final Method BLOCK_POSITION;
    private static final Map<UUID, Pending> OPEN = new ConcurrentHashMap<>();
    private static final Object LOCK = new Object();
    private static Subscription signListener;
    private static Subscription virtualSignListener;
    private static Subscription quitListener;

    static {
        Method open = null;
        Method position = null;
        try {
            Class<?> positionType = Class.forName("io.papermc.paper.math.Position");
            position = positionType.getMethod("block", int.class, int.class, int.class);
            open = Player.class.getMethod("openVirtualSign", positionType, Class.forName("org.bukkit.block.sign.Side"));
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            open = null;
        }
        OPEN_VIRTUAL_SIGN = open;
        BLOCK_POSITION = open == null ? null : position;
    }

    private SignPrompt() {
    }

    public static boolean supported() {
        return OPEN_VIRTUAL_SIGN != null;
    }

    public static Builder ask(Player player) {
        return new Builder(Objects.requireNonNull(player, "player"));
    }

    public static void cancelAll() {
        for (Pending pending : List.copyOf(OPEN.values())) {
            pending.finish(null, ChatPrompt.Reason.CANCELLED);
        }
        synchronized (LOCK) {
            close(signListener);
            close(virtualSignListener);
            close(quitListener);
            signListener = null;
            virtualSignListener = null;
            quitListener = null;
        }
    }

    private static void onSign(SignChangeEvent event) {
        Pending pending = OPEN.get(event.getPlayer().getUniqueId());
        Block block = event.getBlock();
        if (pending != null && block.getWorld().equals(pending.location.getWorld())
                && pending.at(block.getX(), block.getY(), block.getZ())) {
            event.setCancelled(true);
            pending.answer(event.lines());
        }
    }

    private static Subscription listenVirtual() {
        try {
            Class<? extends PlayerEvent> type = Class.forName("io.papermc.paper.event.packet.UncheckedSignChangeEvent")
                    .asSubclass(PlayerEvent.class);
            Method position = type.getMethod("getEditedBlockPosition");
            Method lines = type.getMethod("lines");
            Method x = position.getReturnType().getMethod("blockX");
            Method y = position.getReturnType().getMethod("blockY");
            Method z = position.getReturnType().getMethod("blockZ");
            return Events.listen(type).priority(EventPriority.LOWEST).handler(event -> {
                Pending pending = OPEN.get(event.getPlayer().getUniqueId());
                if (pending == null) {
                    return;
                }
                Object at = ReflectionUtils.invokeUnchecked(position, event);
                if (!pending.at(ReflectionUtils.<Integer>invokeUnchecked(x, at), ReflectionUtils.<Integer>invokeUnchecked(y, at),
                        ReflectionUtils.<Integer>invokeUnchecked(z, at))) {
                    return;
                }
                ((Cancellable) event).setCancelled(true);
                pending.answer(ReflectionUtils.invokeUnchecked(lines, event));
            });
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return null;
        }
    }

    private static void onQuit(PlayerQuitEvent event) {
        Pending pending = OPEN.get(event.getPlayer().getUniqueId());
        if (pending != null) {
            pending.finish(null, ChatPrompt.Reason.QUIT);
        }
    }

    private static void ensureListening() {
        synchronized (LOCK) {
            if (signListener == null || !signListener.active()) {
                signListener = Events.listen(SignChangeEvent.class).priority(EventPriority.LOWEST).handler(SignPrompt::onSign);
                virtualSignListener = listenVirtual();
                quitListener = Events.listen(PlayerQuitEvent.class).priority(EventPriority.MONITOR).handler(SignPrompt::onQuit);
            }
        }
    }

    private static void close(Subscription subscription) {
        if (subscription != null) {
            subscription.close();
        }
    }

    private static final class Pending {
        final Player player;
        final Location location;
        final Consumer<List<String>> onAnswer;
        final Consumer<ChatPrompt.Reason> onCancel;
        volatile ScheduledTask timeout;
        private boolean done;

        Pending(Player player, Location location, Consumer<List<String>> onAnswer, Consumer<ChatPrompt.Reason> onCancel) {
            this.player = player;
            this.location = location;
            this.onAnswer = onAnswer;
            this.onCancel = onCancel;
        }

        boolean at(int x, int y, int z) {
            return x == location.getBlockX() && y == location.getBlockY() && z == location.getBlockZ();
        }

        void answer(List<Component> lines) {
            List<String> text = new ArrayList<>(4);
            for (Component line : lines) {
                text.add(ColorUtils.stripColor(line));
            }
            finish(text, null);
        }

        void finish(List<String> lines, ChatPrompt.Reason reason) {
            synchronized (this) {
                if (done) {
                    return;
                }
                done = true;
            }
            OPEN.remove(player.getUniqueId(), this);
            ScheduledTask task = timeout;
            if (task != null) {
                task.cancel();
            }
            Runnable callback = () -> {
                if (player.isOnline() && location.isWorldLoaded()) {
                    player.sendBlockChange(location, location.getBlock().getBlockData());
                }
                if (lines != null) {
                    onAnswer.accept(lines);
                } else if (onCancel != null) {
                    onCancel.accept(reason);
                }
            };
            if (player.isOnline() && NixLib.isBootstrapped()) {
                NixLib.get().scheduler().runFor(player, callback, callback);
            } else {
                callback.run();
            }
        }
    }

    public static final class Builder {

        private final Player player;
        private final List<Component> template = new ArrayList<>(List.of(Component.empty(), Component.empty(),
                Component.empty(), Component.empty()));
        private Material signType = Material.OAK_SIGN;
        private Duration timeout = Duration.ofSeconds(60);
        private Component chatFallbackMessage = Component.text("Type your answer in chat.");
        private Consumer<ChatPrompt.Reason> onCancel;

        private Builder(Player player) {
            this.player = player;
        }

        public Builder line(int index, String text) {
            template.set(index, ColorUtils.translate(text));
            return this;
        }

        public Builder signType(Material type) {
            if (!type.name().endsWith("_SIGN") || type.name().endsWith("WALL_SIGN")) {
                throw new IllegalArgumentException("sign type must be a standing sign, got " + type);
            }
            this.signType = type;
            return this;
        }

        public Builder timeout(Duration timeout) {
            if (TimeUtils.toTicks(timeout) <= 0) {
                throw new IllegalArgumentException("timeout must be at least one tick");
            }
            this.timeout = timeout;
            return this;
        }

        public Builder chatFallback(Component message) {
            this.chatFallbackMessage = message;
            return this;
        }

        public Builder onCancel(Consumer<ChatPrompt.Reason> onCancel) {
            this.onCancel = onCancel;
            return this;
        }

        public void then(Consumer<List<String>> onAnswer) {
            Objects.requireNonNull(onAnswer, "onAnswer");
            if (!supported()) {
                ChatPrompt.ask(player).message(chatFallbackMessage).timeout(timeout)
                        .onCancel(onCancel).then(text -> onAnswer.accept(List.of(text, "", "", "")));
                return;
            }
            if (Bukkit.getPlayer(player.getUniqueId()) != player) {
                if (onCancel != null) {
                    onCancel.accept(ChatPrompt.Reason.QUIT);
                }
                return;
            }
            ensureListening();
            Location location = player.getLocation().getBlock().getLocation();
            int minY = player.getWorld().getMinHeight();
            location.setY(Math.max(minY, location.getBlockY() - 5));
            Pending pending = new Pending(player, location, onAnswer, onCancel);
            Pending previous = OPEN.put(player.getUniqueId(), pending);
            if (previous != null) {
                previous.finish(null, ChatPrompt.Reason.REPLACED);
            }
            player.sendBlockChange(location, signType.createBlockData());
            player.sendSignChange(location, template);
            try {
                Object position = BLOCK_POSITION.invoke(null, location.getBlockX(), location.getBlockY(), location.getBlockZ());
                OPEN_VIRTUAL_SIGN.invoke(player, position, Side.FRONT);
            } catch (IllegalAccessException | InvocationTargetException e) {
                OPEN.remove(player.getUniqueId(), pending);
                player.sendBlockChange(location, location.getBlock().getBlockData());
                throw new IllegalStateException("could not open a virtual sign", e);
            }
            pending.timeout = NixLib.get().scheduler().runForLater(player,
                    () -> pending.finish(null, ChatPrompt.Reason.TIMEOUT), TimeUtils.toTicks(timeout));
        }
    }
}
