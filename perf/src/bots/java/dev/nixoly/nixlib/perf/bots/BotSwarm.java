package dev.nixoly.nixlib.perf.bots;

import org.geysermc.mcprotocollib.network.Session;
import org.geysermc.mcprotocollib.network.event.session.DisconnectedEvent;
import org.geysermc.mcprotocollib.network.event.session.SessionAdapter;
import org.geysermc.mcprotocollib.network.factory.ClientNetworkSessionFactory;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.session.ClientNetworkSession;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.data.game.ClientCommand;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundLoginPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundPlayerPositionPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundChunkBatchFinishedPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundClientCommandPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundPlayerLoadedPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.level.ServerboundAcceptTeleportationPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.level.ServerboundChunkBatchReceivedPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundMovePlayerPosPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundUseItemPacket;

import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class BotSwarm {

    private static final AtomicInteger JOINED = new AtomicInteger();
    private static final AtomicInteger KICKED = new AtomicInteger();
    private static final AtomicInteger TELEPORTS = new AtomicInteger();
    private static final AtomicInteger SENT = new AtomicInteger();

    private BotSwarm() {
    }

    public static void main(String[] args) throws InterruptedException {
        int port = Integer.parseInt(args[0]);
        int count = Integer.parseInt(args[1]);
        int seconds = Integer.parseInt(args[2]);
        List<Bot> bots = new CopyOnWriteArrayList<>();
        ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor();
        ticker.scheduleAtFixedRate(() -> {
            for (Bot bot : bots) {
                try {
                    bot.tick();
                } catch (RuntimeException e) {
                    System.out.println("tick failed: " + e);
                }
            }
        }, 50, 50, TimeUnit.MILLISECONDS);
        for (int i = 0; i < count; i++) {
            Bot bot = new Bot("Bot" + i, port, new SplittableRandom(i * 31L + 7));
            bots.add(bot);
            bot.connect();
            Thread.sleep(60);
        }
        System.out.println("bots connecting: " + count);
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            Thread.sleep(5000);
            System.out.println("joined=" + JOINED.get() + " disconnected=" + KICKED.get() + " teleports=" + TELEPORTS.get() + " moves-sent=" + SENT.get() + " bot0=" + bots.get(0).where());
            if (KICKED.get() >= count) {
                break;
            }
        }
        ticker.shutdownNow();
        for (Bot bot : bots) {
            bot.session.disconnect("done");
        }
        System.exit(0);
    }

    private static final class Bot extends SessionAdapter {

        private final ClientNetworkSession session;
        private final SplittableRandom random;
        private volatile boolean ready;
        private double x;
        private double y;
        private double z;
        private double spawnX;
        private double spawnZ;
        private double heading;
        private int ticks;
        private int sequence;

        Bot(String name, int port, SplittableRandom random) {
            this.random = random;
            this.heading = random.nextDouble(Math.PI * 2);
            this.session = ClientNetworkSessionFactory.factory()
                    .setAddress("127.0.0.1", port)
                    .setProtocol(new MinecraftProtocol(name))
                    .create();
            session.addListener(this);
        }

        synchronized String where() {
            return String.format(Locale.ROOT, "%.1f %.1f %.1f ready=%s", x, y, z, ready);
        }

        void connect() {
            session.connect(false);
        }

        synchronized void tick() {
            if (!ready || !session.isConnected()) {
                return;
            }
            ticks++;
            heading += random.nextDouble(-0.25, 0.25);
            double dx = x - spawnX;
            double dz = z - spawnZ;
            if (dx * dx + dz * dz > 150 * 150) {
                heading = Math.atan2(-dz, -dx);
            }
            x += Math.cos(heading) * 0.22;
            z += Math.sin(heading) * 0.22;
            session.send(new ServerboundMovePlayerPosPacket(true, false, x, y, z));
            SENT.incrementAndGet();
            if (ticks % 20 == 0 && random.nextBoolean()) {
                session.send(new ServerboundUseItemPacket(Hand.MAIN_HAND, ++sequence, (float) Math.toDegrees(heading), 0F));
            }
        }

        @Override
        public void packetReceived(Session session, Packet packet) {
            if (packet instanceof ClientboundLoginPacket) {
                JOINED.incrementAndGet();
                session.send(ServerboundPlayerLoadedPacket.INSTANCE);
            } else if (packet instanceof ClientboundPlayerPositionPacket position) {
                session.send(new ServerboundAcceptTeleportationPacket(position.getId()));
                TELEPORTS.incrementAndGet();
                synchronized (this) {
                    x = position.getPosition().getX();
                    y = position.getPosition().getY();
                    z = position.getPosition().getZ();
                    if (!ready) {
                        spawnX = x;
                        spawnZ = z;
                    }
                    ready = true;
                }
            } else if (packet instanceof ClientboundSetHealthPacket health && health.getHealth() <= 0F) {
                ready = false;
                session.send(new ServerboundClientCommandPacket(ClientCommand.RESPAWN));
            } else if (packet instanceof ClientboundChunkBatchFinishedPacket) {
                session.send(new ServerboundChunkBatchReceivedPacket(64F));
            }
        }

        @Override
        public void disconnected(DisconnectedEvent event) {
            ready = false;
            if (KICKED.incrementAndGet() <= 3) {
                System.out.println("disconnected: " + event.getReason());
            }
        }
    }
}
