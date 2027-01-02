package dev.nixoly.nixlib.proxy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.exceptions.JedisException;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisMessengerTest {

    private FakeRedis redis;
    private final List<RedisMessenger> opened = new ArrayList<>();

    @BeforeEach
    void start() throws IOException {
        redis = new FakeRedis();
    }

    @AfterEach
    void stop() throws IOException {
        opened.forEach(RedisMessenger::close);
        redis.close();
    }

    @Test
    void otherServersReceiveButTheSenderDoesNot() throws Exception {
        RedisMessenger lobby = connect("lobby", false);
        RedisMessenger game = connect("game", false);
        LinkedBlockingQueue<String> lobbyGot = new LinkedBlockingQueue<>();
        LinkedBlockingQueue<String> gameGot = new LinkedBlockingQueue<>();
        lobby.listen("party", (sender, payload) -> lobbyGot.add(sender + ":" + payload));
        game.listen("party", (sender, payload) -> gameGot.add(sender + ":" + payload));
        awaitConnected(lobby, game);

        lobby.publish("party", "invite\nsteve").get(5, TimeUnit.SECONDS);

        assertThat(gameGot.poll(5, TimeUnit.SECONDS)).isEqualTo("lobby:invite\nsteve");
        assertThat(lobbyGot.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void ownMessagesCanBeReceivedOnRequest() throws Exception {
        RedisMessenger solo = connect("solo", true);
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        solo.listen("sync", (sender, payload) -> {
            throw new IllegalStateException("listener bug");
        });
        solo.listen("sync", (sender, payload) -> got.add(payload));
        awaitConnected(solo);

        solo.publish("sync", "a").get(5, TimeUnit.SECONDS);
        solo.publish("other", "ignored").get(5, TimeUnit.SECONDS);
        solo.publish("sync", "b").get(5, TimeUnit.SECONDS);

        assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("a");
        assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("b");
    }

    @Test
    void subscriberReconnectsAfterTheServerDropsIt() throws Exception {
        RedisMessenger lobby = connect("lobby", false);
        RedisMessenger game = connect("game", false);
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        game.listen("party", (sender, payload) -> got.add(payload));
        awaitConnected(lobby, game);

        redis.dropSubscribers();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (redis.subscriberCount() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        lobby.publish("party", "after").get(5, TimeUnit.SECONDS);

        assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("after");
    }

    private RedisMessenger connect(String id, boolean own) {
        return connect(messenger(id).receiveOwnMessages(own));
    }

    private RedisMessenger connect(String id, Executor publisher, Executor delivery) {
        return connect(messenger(id).publishOn(publisher).deliverOn(delivery));
    }

    private RedisMessenger connect(RedisMessenger.Builder builder) {
        RedisMessenger messenger = builder.connect();
        opened.add(messenger);
        return messenger;
    }

    private RedisMessenger.Builder messenger(String id) {
        return RedisMessenger.builder("test")
                .address("127.0.0.1", redis.port())
                .serverId(id)
                .reconnectDelay(Duration.ofMillis(50))
                .deliverOn(Runnable::run)
                .publishOn(Runnable::run);
    }

    private static void awaitConnected(RedisMessenger... messengers) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        for (RedisMessenger messenger : messengers) {
            while (!messenger.connected() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertThat(messenger.connected()).isTrue();
        }
    }

    static final class FakeRedis implements AutoCloseable {

        private final ServerSocket socket = new ServerSocket(0);
        private final List<Subscriber> subscribers = new CopyOnWriteArrayList<>();
        private final List<Socket> clients = new CopyOnWriteArrayList<>();
        final AtomicInteger subscriptions = new AtomicInteger();
        volatile boolean ignorePings;

        record Subscriber(Socket socket, OutputStream out, String pattern) {
        }

        FakeRedis() throws IOException {
            Thread acceptor = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket client = socket.accept();
                        clients.add(client);
                        Thread worker = new Thread(() -> serve(client));
                        worker.setDaemon(true);
                        worker.start();
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        int subscriberCount() {
            return subscribers.size();
        }

        void dropSubscribers() throws IOException {
            for (Subscriber subscriber : subscribers) {
                subscribers.remove(subscriber);
                subscriber.socket.close();
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
            for (Socket client : clients) {
                client.close();
            }
        }

        private void serve(Socket client) {
            try (client) {
                InputStream in = new BufferedInputStream(client.getInputStream());
                OutputStream out = client.getOutputStream();
                while (true) {
                    List<String> command = readCommand(in);
                    if (command == null) {
                        return;
                    }
                    switch (command.get(0).toUpperCase(Locale.ROOT)) {
                        case "PING" -> {
                            if (!ignorePings) {
                                boolean subscribed = subscribers.stream().anyMatch(s -> s.socket == client);
                                write(out, subscribed ? array(bulk("pong"), bulk("")) : "+PONG\r\n");
                            }
                        }
                        case "SUBSCRIBE" -> {
                            subscribers.add(new Subscriber(client, out, command.get(1)));
                            subscriptions.incrementAndGet();
                            write(out, array(bulk("subscribe"), bulk(command.get(1)), ":1\r\n"));
                        }
                        case "PSUBSCRIBE" -> {
                            String pattern = command.get(1);
                            subscribers.add(new Subscriber(client, out, pattern));
                            write(out, array(bulk("psubscribe"), bulk(pattern), ":1\r\n"));
                        }
                        case "PUNSUBSCRIBE" -> {
                            subscribers.removeIf(s -> s.socket == client);
                            write(out, array(bulk("punsubscribe"), "$-1\r\n", ":0\r\n"));
                        }
                        case "PUBLISH" -> {
                            int delivered = 0;
                            for (Subscriber subscriber : subscribers) {
                                if (command.get(1).equals(subscriber.pattern)) {
                                    delivered++;
                                    write(subscriber.out, array(bulk("message"), bulk(command.get(1)), bulk(command.get(2))));
                                    continue;
                                }
                                String prefix = subscriber.pattern.substring(0, subscriber.pattern.length() - 1);
                                if (command.get(1).startsWith(prefix)) {
                                    delivered++;
                                    write(subscriber.out, array(bulk("pmessage"), bulk(subscriber.pattern),
                                            bulk(command.get(1)), bulk(command.get(2))));
                                }
                            }
                            write(out, ":" + delivered + "\r\n");
                        }
                        default -> write(out, "+OK\r\n");
                    }
                }
            } catch (IOException e) {
                subscribers.removeIf(s -> s.socket == client);
            }
        }

        private static void write(OutputStream out, String text) throws IOException {
            synchronized (out) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }

        private static String array(String... parts) {
            return "*" + parts.length + "\r\n" + String.join("", parts);
        }

        private static String bulk(String text) {
            return "$" + text.getBytes(StandardCharsets.UTF_8).length + "\r\n" + text + "\r\n";
        }

        private static List<String> readCommand(InputStream in) throws IOException {
            String header = readLine(in);
            if (header == null) {
                return null;
            }
            int count = Integer.parseInt(header.substring(1));
            List<String> parts = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int length = Integer.parseInt(readLine(in).substring(1));
                byte[] data = in.readNBytes(length);
                in.readNBytes(2);
                parts.add(new String(data, StandardCharsets.UTF_8));
            }
            return parts;
        }

        private static String readLine(InputStream in) throws IOException {
            StringBuilder line = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\r') {
                    in.read();
                    return line.toString();
                }
                line.append((char) c);
            }
            return null;
        }
    }

    @Test
    void plainChannelCarriesTheMessageUnchanged() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        try (RedisChannel receiver = channel().onMessage(got::add).connect(); RedisChannel sender = channel().connect()) {
            awaitSubscribers(1);
            assertThat(sender.publish("{\"v\":1}")).isTrue();

            assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("{\"v\":1}");
            assertThat(receiver.connected()).isTrue();
            assertThat(sender.connected()).isFalse();
        }
    }

    @Test
    void plainChannelComesBackAfterASilentServer() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        redis.ignorePings = true;
        try (RedisChannel receiver = channel().keepAlive(Duration.ofMillis(100)).onMessage(got::add).connect();
             RedisChannel sender = channel().connect()) {
            awaitSubscribers(2);
            redis.ignorePings = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!receiver.connected() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            Thread.sleep(500);
            int connections = redis.subscriptions.get();
            Thread.sleep(500);

            assertThat(redis.subscriptions).hasValue(connections);
            sender.publish("back");
            assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("back");
        }
    }

    @Test
    void plainChannelDropsFloodsAndSurvivesABrokenHandler() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        try (RedisChannel receiver = channel().maxReceivedPerSecond(3).onMessage(message -> {
            got.add(message);
            throw new IllegalStateException("handler bug");
        }).connect(); RedisChannel sender = channel().connect()) {
            awaitSubscribers(1);
            for (int i = 0; i < 20; i++) {
                sender.publish("m" + i);
            }
            assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("m0");
            Thread.sleep(300);

            assertThat(got).containsExactly("m1", "m2");
            assertThat(receiver.connected()).isTrue();
        }
    }

    @Test
    void connectingDoesNotWaitForASilentServer() throws Exception {
        try (ServerSocket silent = new ServerSocket(0)) {
            int port = silent.getLocalPort();
            long before = System.nanoTime();
            RedisChannel channel = RedisChannel.builder("test").address("127.0.0.1", port).onMessage(message -> {
            }).connect();
            RedisMessenger messenger = RedisMessenger.builder("test").address("127.0.0.1", port).connect();
            RedisLock lock = RedisLock.builder("test").address("127.0.0.1", port).connect();
            Duration connecting = Duration.ofNanos(System.nanoTime() - before);
            channel.publish("nobody answers");
            Thread.sleep(200);
            long closing = System.nanoTime();
            channel.close();
            messenger.close();
            lock.close();

            assertThat(connecting).isLessThan(Duration.ofSeconds(2));
            assertThat(Duration.ofNanos(System.nanoTime() - closing)).isLessThan(Duration.ofSeconds(10));
        }
    }

    @Test
    void closingWhileTheConnectionOpensKeepsItClosed() throws Exception {
        try (ServerSocket slow = new ServerSocket(0)) {
            RedisOptions options = new RedisOptions();
            options.address = new HostAndPort("127.0.0.1", slow.getLocalPort());
            LazyRedis lazy = options.lazy(options.client("test"));
            Thread opener = new Thread(lazy::get);
            opener.start();
            Socket accepted = slow.accept();
            lazy.close();
            accepted.close();
            opener.join(TimeUnit.SECONDS.toMillis(5));

            assertThat(opener.isAlive()).isFalse();
            assertThatThrownBy(() -> lazy.get().publish("test", "late")).isInstanceOf(JedisException.class);
        }
    }

    @Test
    void closingAPlainChannelSendsWhatIsStillQueued() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        try (RedisChannel receiver = channel().onMessage(got::add).connect()) {
            awaitSubscribers(1);
            RedisChannel sender = channel().connect();
            for (int i = 0; i < 50; i++) {
                assertThat(sender.publish("m" + i)).isTrue();
            }
            sender.close();

            assertThat(sender.publish("late")).isFalse();
            for (int i = 0; i < 50; i++) {
                assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("m" + i);
            }
            assertThat(receiver.connected()).isTrue();
        }
    }

    @Test
    void closingAPlainChannelTellsAboutAMessageItCouldNotSend() throws Exception {
        List<String> warnings = new CopyOnWriteArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setFilter(line -> {
            warnings.add(line.getMessage());
            return false;
        });
        try (ServerSocket silent = new ServerSocket(0)) {
            RedisChannel sender = RedisChannel.builder("test").address("127.0.0.1", silent.getLocalPort())
                    .timeout(Duration.ofMillis(500)).logger(logger).connect();
            sender.publish("lost");
            sender.close();
        }

        assertThat(warnings).singleElement().asString().startsWith("Could not publish to Redis channel test");
    }

    @Test
    void plainChannelSurvivesAnErrorInTheHandler() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        try (RedisChannel receiver = channel().onMessage(message -> {
            if (message.equals("nested too deep")) {
                throw new StackOverflowError();
            }
            got.add(message);
        }).connect(); RedisChannel sender = channel().connect()) {
            awaitSubscribers(1);
            sender.publish("nested too deep");
            sender.publish("fine");

            assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("fine");
            assertThat(receiver.connected()).isTrue();
        }
    }

    @Test
    void messengerSurvivesAnErrorInAListener() throws Exception {
        RedisMessenger lobby = connect("lobby", false);
        RedisMessenger game = connect("game", false);
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        game.listen("state", (sender, payload) -> {
            if (payload.equals("nested too deep")) {
                throw new StackOverflowError();
            }
            got.add(payload);
        });
        awaitConnected(lobby, game);

        lobby.publish("state", "nested too deep").get(5, TimeUnit.SECONDS);
        lobby.publish("state", "fine").get(5, TimeUnit.SECONDS);

        assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("fine");
        assertThat(game.connected()).isTrue();
    }

    @Test
    void messagesOfAChannelArriveInTheOrderTheyWereSent() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            RedisMessenger lobby = connect("lobby", threads, Runnable::run);
            RedisMessenger game = connect("game", false);
            List<String> got = new CopyOnWriteArrayList<>();
            game.listen("state", (sender, payload) -> got.add(payload));
            awaitConnected(lobby, game);

            List<String> sent = new ArrayList<>();
            CompletableFuture<Long> last = null;
            for (int i = 0; i < 500; i++) {
                sent.add("s" + i);
                last = lobby.publish("state", "s" + i);
            }
            last.get(10, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (got.size() < sent.size() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }

            assertThat(got).containsExactlyElementsOf(sent);
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void closingAMessengerSendsWhatIsStillQueued() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            RedisMessenger lobby = connect("lobby", task -> threads.execute(() -> {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                task.run();
            }), Runnable::run);
            RedisMessenger game = connect("game", false);
            LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
            game.listen("state", (sender, payload) -> got.add(payload));
            awaitConnected(lobby, game);

            for (int i = 0; i < 10; i++) {
                lobby.publish("state", "s" + i);
            }
            lobby.close();

            for (int i = 0; i < 10; i++) {
                assertThat(got.poll(2, TimeUnit.SECONDS)).isEqualTo("s" + i);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void aBusyDeliveryExecutorDoesNotCostTheConnection() throws Exception {
        AtomicInteger deliveries = new AtomicInteger();
        RedisMessenger game = connect("game", Runnable::run, task -> {
            if (deliveries.incrementAndGet() == 1) {
                throw new RejectedExecutionException("queue full");
            }
            task.run();
        });
        RedisMessenger lobby = connect("lobby", false);
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        game.listen("state", (sender, payload) -> got.add(payload));
        awaitConnected(lobby, game);

        lobby.publish("state", "first").get(5, TimeUnit.SECONDS);
        lobby.publish("state", "second").get(5, TimeUnit.SECONDS);

        assertThat(got.poll(2, TimeUnit.SECONDS)).isEqualTo("second");
        assertThat(game.connected()).isTrue();
    }

    private RedisChannel.Builder channel() {
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        return RedisChannel.builder("glaet:alerts").address("127.0.0.1", redis.port())
                .reconnectDelay(Duration.ofMillis(50), Duration.ofMillis(100)).logger(quiet);
    }

    private void awaitSubscribers(int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (redis.subscriptions.get() < count && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(redis.subscriptions.get()).isGreaterThanOrEqualTo(count);
    }
}
