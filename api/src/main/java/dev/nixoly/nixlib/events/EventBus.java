package dev.nixoly.nixlib.events;

import dev.nixoly.nixlib.NixLib;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class EventBus {

    private static final Comparator<Listener> ORDER = Comparator
            .comparingInt((Listener l) -> -l.priority)
            .thenComparingLong(l -> l.sequence);

    private final Map<Class<?>, List<Listener>> listeners = new ConcurrentHashMap<>();
    private final Map<Class<?>, Listener[]> dispatch = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public <T> Subscription on(Class<T> type, Consumer<? super T> handler) {
        return on(type, 0, false, handler);
    }

    public <T> Subscription on(Class<T> type, int priority, boolean receiveCancelled, Consumer<? super T> handler) {
        Listener listener = new Listener(type, castHandler(handler), priority, receiveCancelled, sequence.incrementAndGet());
        synchronized (listeners) {
            listeners.computeIfAbsent(type, k -> new ArrayList<>()).add(listener);
            dispatch.clear();
        }
        return Subscription.of(() -> remove(listener));
    }

    public Subscription subscribeAll(Object holder) {
        List<Method> annotated = new ArrayList<>();
        Method[] declared = holder.getClass().getDeclaredMethods();
        for (Method method : declared) {
            if (method.getAnnotation(Subscribe.class) == null || bridgeTo(method, declared)) continue;
            if (method.getParameterCount() != 1) {
                throw new IllegalArgumentException("@Subscribe method must take exactly one argument: " + method);
            }
            annotated.add(method);
        }
        List<Subscription> subscriptions = new ArrayList<>();
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        for (Method method : annotated) {
            Subscribe meta = method.getAnnotation(Subscribe.class);
            method.setAccessible(true);
            MethodHandle handle;
            try {
                handle = lookup.unreflect(method).bindTo(holder);
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("cannot access " + method, e);
            }
            Class<?> type = method.getParameterTypes()[0];
            subscriptions.add(on(type, meta.priority(), meta.receiveCancelled(), event -> invoke(handle, method, event)));
        }
        return Subscription.of(() -> subscriptions.forEach(Subscription::close));
    }

    public <T> T post(T event) {
        Listener[] targets = dispatch.get(event.getClass());
        if (targets == null) {
            targets = resolve(event.getClass());
        }
        for (Listener listener : targets) {
            if (event instanceof Cancellable c && c.isCancelled() && !listener.receiveCancelled) continue;
            try {
                listener.handler.accept(event);
            } catch (RuntimeException e) {
                NixLib.logger().log(Level.SEVERE, "Event handler for " + listener.type.getSimpleName() + " failed", e);
            }
        }
        return event;
    }

    public void unsubscribe(Class<?> type) {
        synchronized (listeners) {
            listeners.remove(type);
            dispatch.clear();
        }
    }

    public void clear() {
        synchronized (listeners) {
            listeners.clear();
            dispatch.clear();
        }
    }

    public int listenerCount() {
        synchronized (listeners) {
            int n = 0;
            for (List<Listener> v : listeners.values()) n += v.size();
            return n;
        }
    }

    private void remove(Listener listener) {
        synchronized (listeners) {
            List<Listener> list = listeners.get(listener.type);
            if (list != null && list.remove(listener)) {
                if (list.isEmpty()) {
                    listeners.remove(listener.type);
                }
                dispatch.clear();
            }
        }
    }

    private Listener[] resolve(Class<?> eventType) {
        List<Listener> matched = new ArrayList<>();
        synchronized (listeners) {
            for (Class<?> type : hierarchy(eventType)) {
                List<Listener> list = listeners.get(type);
                if (list != null) {
                    matched.addAll(list);
                }
            }
            matched.sort(ORDER);
            Listener[] resolved = matched.toArray(new Listener[0]);
            dispatch.put(eventType, resolved);
            return resolved;
        }
    }

    private static boolean bridgeTo(Method bridge, Method[] declared) {
        if (!bridge.isBridge() || bridge.getParameterCount() != 1) return false;
        for (Method method : declared) {
            if (!method.isBridge() && method.getName().equals(bridge.getName()) && method.getParameterCount() == 1
                    && bridge.getParameterTypes()[0].isAssignableFrom(method.getParameterTypes()[0])) {
                return true;
            }
        }
        return false;
    }

    private static Set<Class<?>> hierarchy(Class<?> type) {
        Set<Class<?>> seen = new HashSet<>();
        Deque<Class<?>> queue = new ArrayDeque<>();
        queue.add(type);
        while (!queue.isEmpty()) {
            Class<?> current = queue.poll();
            if (!seen.add(current)) continue;
            Class<?> parent = current.getSuperclass();
            if (parent != null) {
                queue.add(parent);
            }
            for (Class<?> iface : current.getInterfaces()) {
                queue.add(iface);
            }
        }
        return seen;
    }

    private static void invoke(MethodHandle handle, Method method, Object event) {
        try {
            handle.invoke(event);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("event dispatch failed for " + method.getName(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Consumer<Object> castHandler(Consumer<?> handler) {
        return (Consumer<Object>) handler;
    }

    private record Listener(Class<?> type, Consumer<Object> handler, int priority, boolean receiveCancelled, long sequence) {
    }
}
