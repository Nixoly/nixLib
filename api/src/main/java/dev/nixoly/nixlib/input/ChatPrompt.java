package dev.nixoly.nixlib.input;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.events.Events;
import dev.nixoly.nixlib.events.Subscription;
import dev.nixoly.nixlib.scheduler.ScheduledTask;
import dev.nixoly.nixlib.utils.TimeUtils;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

public final class ChatPrompt<T> {

    public enum Reason {
        TIMEOUT,
        CANCELLED,
        QUIT,
        REPLACED,
        TOO_MANY_ATTEMPTS
    }

    private static final Map<UUID, ChatPrompt<?>> ACTIVE = new ConcurrentHashMap<>();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final Object LISTEN_LOCK = new Object();
    private static Plugin listeningFor;
    private static Subscription chatListener;
    private static Subscription quitListener;

    private final UUID playerId;
    private final Function<String, ? extends T> parser;
    private final Component error;
    private final int maxAttempts;
    private final Set<String> cancelWords;
    private final Consumer<Reason> onCancel;
    private final Consumer<? super T> onAnswer;
    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicBoolean done = new AtomicBoolean();
    private volatile ScheduledTask timeoutTask;

    private ChatPrompt(Builder<T> builder, Consumer<? super T> onAnswer) {
        this.playerId = builder.player.getUniqueId();
        this.parser = builder.parser;
        this.error = builder.error;
        this.maxAttempts = builder.maxAttempts;
        this.cancelWords = builder.cancelWords;
        this.onCancel = builder.onCancel;
        this.onAnswer = onAnswer;
    }

    public static Builder<String> ask(Player player) {
        return new Builder<>(Objects.requireNonNull(player, "player"));
    }

    public static boolean isWaiting(UUID playerId) {
        return ACTIVE.containsKey(playerId);
    }

    public static void cancelAll() {
        List<ChatPrompt<?>> open = new ArrayList<>(ACTIVE.values());
        for (ChatPrompt<?> prompt : open) {
            prompt.finishNow(Reason.CANCELLED);
        }
        synchronized (LISTEN_LOCK) {
            closeListeners();
        }
    }

    public boolean active() {
        return !done.get();
    }

    public void cancel() {
        finish(Reason.CANCELLED);
    }

    private void accept(Player player, String text) {
        String input = text.trim();
        if (cancelWords.stream().anyMatch(input::equalsIgnoreCase)) {
            finish(Reason.CANCELLED);
            return;
        }
        T value;
        try {
            value = parser.apply(input);
        } catch (RuntimeException invalid) {
            value = null;
        }
        if (value == null) {
            if (error != null) {
                player.sendMessage(error);
            }
            if (maxAttempts > 0 && attempts.incrementAndGet() >= maxAttempts) {
                finish(Reason.TOO_MANY_ATTEMPTS);
            }
            return;
        }
        if (complete()) {
            T answer = value;
            dispatch(player, () -> onAnswer.accept(answer));
        }
    }

    private void finish(Reason reason) {
        if (!complete() || onCancel == null) {
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) {
            onCancel.accept(reason);
        } else {
            dispatch(player, () -> onCancel.accept(reason));
        }
    }

    private void finishNow(Reason reason) {
        if (complete() && onCancel != null) {
            onCancel.accept(reason);
        }
    }

    private boolean complete() {
        if (!done.compareAndSet(false, true)) {
            return false;
        }
        ACTIVE.remove(playerId, this);
        ScheduledTask task = timeoutTask;
        if (task != null) {
            task.cancel();
        }
        return true;
    }

    private static void dispatch(Player player, Runnable task) {
        if (NixLib.isBootstrapped() && player.isOnline()) {
            NixLib.get().scheduler().runFor(player, task, task);
        } else {
            task.run();
        }
    }

    private static void onChat(AsyncChatEvent event) {
        ChatPrompt<?> prompt = ACTIVE.get(event.getPlayer().getUniqueId());
        if (prompt == null) {
            return;
        }
        event.setCancelled(true);
        prompt.accept(event.getPlayer(), PLAIN.serialize(event.originalMessage()));
    }

    private static void onQuit(PlayerQuitEvent event) {
        ChatPrompt<?> prompt = ACTIVE.get(event.getPlayer().getUniqueId());
        if (prompt != null) {
            prompt.finishNow(Reason.QUIT);
        }
    }

    private static void ensureListening() {
        synchronized (LISTEN_LOCK) {
            Plugin plugin = NixLib.get().plugin();
            if (listeningFor == plugin && chatListener != null && chatListener.active()) {
                return;
            }
            closeListeners();
            chatListener = Events.listen(AsyncChatEvent.class).priority(EventPriority.LOWEST).handler(ChatPrompt::onChat);
            quitListener = Events.listen(PlayerQuitEvent.class).priority(EventPriority.MONITOR).handler(ChatPrompt::onQuit);
            listeningFor = plugin;
        }
    }

    private static void closeListeners() {
        if (chatListener != null) {
            chatListener.close();
            chatListener = null;
        }
        if (quitListener != null) {
            quitListener.close();
            quitListener = null;
        }
        listeningFor = null;
    }

    public static final class Builder<T> {

        private final Player player;
        private final Function<String, ? extends T> parser;
        private final Component error;
        private Component message;
        private Duration timeout = Duration.ofSeconds(60);
        private int maxAttempts;
        private Set<String> cancelWords = Set.of("cancel");
        private Consumer<Reason> onCancel;

        @SuppressWarnings("unchecked")
        private Builder(Player player) {
            this.player = player;
            this.parser = text -> (T) text;
            this.error = null;
        }

        private Builder(Builder<?> from, Function<String, ? extends T> parser, Component error) {
            this.player = from.player;
            this.parser = parser;
            this.error = error;
            this.message = from.message;
            this.timeout = from.timeout;
            this.maxAttempts = from.maxAttempts;
            this.cancelWords = from.cancelWords;
            this.onCancel = from.onCancel;
        }

        public Builder<T> message(Component message) {
            this.message = message;
            return this;
        }

        public <R> Builder<R> parse(Function<String, ? extends R> parser, Component error) {
            return new Builder<>(this, Objects.requireNonNull(parser, "parser"), error);
        }

        public Builder<T> maxAttempts(int attempts) {
            if (attempts < 1) {
                throw new IllegalArgumentException("attempts must be at least 1");
            }
            this.maxAttempts = attempts;
            return this;
        }

        public Builder<T> timeout(Duration timeout) {
            if (TimeUtils.toTicks(timeout) <= 0L) {
                throw new IllegalArgumentException("timeout must be at least one tick");
            }
            this.timeout = timeout;
            return this;
        }

        public Builder<T> cancelWords(String... words) {
            Set<String> out = new HashSet<>();
            for (String word : words) {
                if (word != null && !word.isBlank()) {
                    out.add(word.trim());
                }
            }
            this.cancelWords = Set.copyOf(out);
            return this;
        }

        public Builder<T> onCancel(Consumer<Reason> onCancel) {
            this.onCancel = onCancel;
            return this;
        }

        public ChatPrompt<T> then(Consumer<? super T> onAnswer) {
            Objects.requireNonNull(onAnswer, "onAnswer");
            ChatPrompt<T> prompt = new ChatPrompt<>(this, onAnswer);
            if (Bukkit.getPlayer(prompt.playerId) != player) {
                prompt.finish(Reason.QUIT);
                return prompt;
            }
            ensureListening();
            ChatPrompt<?> previous = ACTIVE.put(prompt.playerId, prompt);
            if (previous != null) {
                previous.finish(Reason.REPLACED);
            }
            if (message != null) {
                player.sendMessage(message);
            }
            prompt.timeoutTask = NixLib.get().scheduler()
                    .runForLater(player, () -> prompt.finish(Reason.TIMEOUT), TimeUtils.toTicks(timeout));
            if (!prompt.active()) {
                prompt.timeoutTask.cancel();
            }
            return prompt;
        }
    }
}
