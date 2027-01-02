package dev.nixoly.nixlib.data;

import dev.nixoly.nixlib.NixLib;
import dev.nixoly.nixlib.concurrent.Futures;
import dev.nixoly.nixlib.serializers.ItemArrayCodec;
import dev.nixoly.nixlib.world.WorldThreadAccess;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class PlayerSnapshot {

    public enum Part {
        INVENTORY,
        ENDER_CHEST,
        EXPERIENCE,
        HEALTH,
        FOOD,
        EFFECTS,
        GAME_MODE,
        FLIGHT,
        LOCATION
    }

    private static final int MAGIC = 0x4E585053;
    private static final int FORMAT = 1;

    private final ItemStack[] inventory;
    private final ItemStack[] enderChest;
    private final int heldSlot;
    private final int level;
    private final float exp;
    private final int totalExperience;
    private final double health;
    private final int food;
    private final float saturation;
    private final float exhaustion;
    private final int fireTicks;
    private final int remainingAir;
    private final GameMode gameMode;
    private final boolean allowFlight;
    private final boolean flying;
    private final UUID worldId;
    private final double x;
    private final double y;
    private final double z;
    private final float yaw;
    private final float pitch;
    private final List<PotionEffect> effects;
    private final ItemStack[] cursor;

    private PlayerSnapshot(ItemStack[] inventory, ItemStack[] enderChest, int heldSlot, int level, float exp,
                           int totalExperience, double health, int food, float saturation, float exhaustion,
                           int fireTicks, int remainingAir, GameMode gameMode, boolean allowFlight, boolean flying,
                           UUID worldId, double x, double y, double z, float yaw, float pitch,
                           List<PotionEffect> effects, ItemStack[] cursor) {
        this.inventory = inventory;
        this.enderChest = enderChest;
        this.heldSlot = heldSlot;
        this.level = level;
        this.exp = exp;
        this.totalExperience = totalExperience;
        this.health = health;
        this.food = food;
        this.saturation = saturation;
        this.exhaustion = exhaustion;
        this.fireTicks = fireTicks;
        this.remainingAir = remainingAir;
        this.gameMode = gameMode;
        this.allowFlight = allowFlight;
        this.flying = flying;
        this.worldId = worldId;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.effects = List.copyOf(effects);
        this.cursor = cursor;
    }

    public static PlayerSnapshot capture(Player player) {
        PlayerInventory inv = player.getInventory();
        Location at = player.getLocation();
        World world = at.getWorld();
        return new PlayerSnapshot(
                ItemArrayCodec.snapshot(inv.getContents()),
                ItemArrayCodec.snapshot(player.getEnderChest().getContents()),
                inv.getHeldItemSlot(),
                player.getLevel(), player.getExp(), player.getTotalExperience(),
                player.getHealth(), player.getFoodLevel(), player.getSaturation(), player.getExhaustion(),
                player.getFireTicks(), player.getRemainingAir(),
                player.getGameMode(), player.getAllowFlight(), player.isFlying(),
                world == null ? null : world.getUID(), at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch(),
                new ArrayList<>(player.getActivePotionEffects()),
                ItemArrayCodec.snapshot(new ItemStack[]{player.getItemOnCursor()}));
    }

    @SuppressWarnings("deprecation")
    public static void reset(Player player) {
        player.getInventory().clear();
        player.setItemOnCursor(null);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(5.0F);
        player.setExhaustion(0.0F);
        player.setFireTicks(0);
        player.setRemainingAir(player.getMaximumAir());
        player.setFallDistance(0.0F);
        player.setTotalExperience(0);
        player.setLevel(0);
        player.setExp(0.0F);
    }

    public CompletableFuture<Boolean> restore(Player player) {
        return restore(player, EnumSet.allOf(Part.class));
    }

    public CompletableFuture<Boolean> restore(Player player, Set<Part> parts) {
        Set<Part> wanted = parts.isEmpty() ? EnumSet.noneOf(Part.class) : EnumSet.copyOf(parts);
        if (WorldThreadAccess.canReadBlocks(player) || !NixLib.isBootstrapped()) {
            return apply(player, wanted);
        }
        CompletableFuture<Void> start = new CompletableFuture<>();
        CompletableFuture<Boolean> result = Futures.onEntity(start, player).thenCompose(ignored -> apply(player, wanted));
        start.complete(null);
        return result;
    }

    public Location location() {
        World world = worldId == null ? null : Bukkit.getWorld(worldId);
        return world == null ? null : new Location(world, x, y, z, yaw, pitch);
    }

    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(FORMAT);
            writeBytes(out, ItemArrayCodec.encode(inventory));
            writeBytes(out, ItemArrayCodec.encode(enderChest));
            out.writeInt(heldSlot);
            out.writeInt(level);
            out.writeFloat(exp);
            out.writeInt(totalExperience);
            out.writeDouble(health);
            out.writeInt(food);
            out.writeFloat(saturation);
            out.writeFloat(exhaustion);
            out.writeInt(fireTicks);
            out.writeInt(remainingAir);
            out.writeUTF(gameMode.name());
            out.writeBoolean(allowFlight);
            out.writeBoolean(flying);
            out.writeBoolean(worldId != null);
            if (worldId != null) {
                out.writeLong(worldId.getMostSignificantBits());
                out.writeLong(worldId.getLeastSignificantBits());
            }
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
            out.writeFloat(yaw);
            out.writeFloat(pitch);
            out.writeInt(effects.size());
            for (PotionEffect effect : effects) {
                out.writeUTF(effectName(effect.getType()));
                out.writeInt(effect.getDuration());
                out.writeInt(effect.getAmplifier());
                out.writeBoolean(effect.isAmbient());
                out.writeBoolean(effect.hasParticles());
                out.writeBoolean(effect.hasIcon());
            }
            writeBytes(out, ItemArrayCodec.encode(cursor));
        } catch (IOException e) {
            throw new IllegalStateException("snapshot encoding failed", e);
        }
        return bytes.toByteArray();
    }

    public static PlayerSnapshot decode(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC) {
                throw new IllegalArgumentException("not a player snapshot");
            }
            int format = in.readUnsignedByte();
            if (format != FORMAT) {
                throw new IllegalArgumentException("unknown player snapshot format " + format);
            }
            ItemStack[] inventory = ItemArrayCodec.decode(readBytes(in));
            ItemStack[] enderChest = ItemArrayCodec.decode(readBytes(in));
            int heldSlot = in.readInt();
            int level = in.readInt();
            float exp = in.readFloat();
            int totalExperience = in.readInt();
            double health = in.readDouble();
            int food = in.readInt();
            float saturation = in.readFloat();
            float exhaustion = in.readFloat();
            int fireTicks = in.readInt();
            int remainingAir = in.readInt();
            GameMode gameMode = GameMode.valueOf(in.readUTF());
            boolean allowFlight = in.readBoolean();
            boolean flying = in.readBoolean();
            UUID worldId = in.readBoolean() ? new UUID(in.readLong(), in.readLong()) : null;
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            float yaw = in.readFloat();
            float pitch = in.readFloat();
            int count = in.readInt();
            if (count < 0 || count > 256) {
                throw new IllegalArgumentException("corrupt effect count " + count);
            }
            List<PotionEffect> effects = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                PotionEffectType type = effectType(in.readUTF());
                int duration = in.readInt();
                int amplifier = in.readInt();
                boolean ambient = in.readBoolean();
                boolean particles = in.readBoolean();
                boolean icon = in.readBoolean();
                if (type != null) {
                    effects.add(new PotionEffect(type, duration, amplifier, ambient, particles, icon));
                }
            }
            ItemStack[] cursor = in.available() > 0 ? ItemArrayCodec.decode(readBytes(in)) : new ItemStack[1];
            return new PlayerSnapshot(inventory, enderChest, heldSlot, level, exp, totalExperience, health, food,
                    saturation, exhaustion, fireTicks, remainingAir, gameMode, allowFlight, flying, worldId,
                    x, y, z, yaw, pitch, effects, cursor);
        } catch (IOException e) {
            throw new IllegalArgumentException("not a player snapshot", e);
        }
    }

    @SuppressWarnings("deprecation")
    private CompletableFuture<Boolean> apply(Player player, Set<Part> parts) {
        if (parts.contains(Part.INVENTORY)) {
            PlayerInventory inv = player.getInventory();
            inv.setContents(ItemArrayCodec.snapshot(inventory));
            player.setItemOnCursor(ItemArrayCodec.snapshot(cursor)[0]);
            inv.setHeldItemSlot(heldSlot);
        }
        if (parts.contains(Part.ENDER_CHEST)) {
            player.getEnderChest().setContents(ItemArrayCodec.snapshot(enderChest));
        }
        if (parts.contains(Part.EXPERIENCE)) {
            player.setTotalExperience(totalExperience);
            player.setLevel(level);
            player.setExp(exp);
        }
        if (parts.contains(Part.GAME_MODE)) {
            player.setGameMode(gameMode);
        }
        if (parts.contains(Part.FLIGHT)) {
            player.setAllowFlight(allowFlight);
            player.setFlying(allowFlight && flying);
        }
        if (parts.contains(Part.FOOD)) {
            player.setFoodLevel(food);
            player.setSaturation(saturation);
            player.setExhaustion(exhaustion);
        }
        if (parts.contains(Part.EFFECTS)) {
            for (PotionEffect effect : player.getActivePotionEffects()) {
                player.removePotionEffect(effect.getType());
            }
            player.addPotionEffects(effects);
        }
        if (parts.contains(Part.HEALTH)) {
            player.setHealth(Math.min(health > 0.0 ? health : 1.0, player.getMaxHealth()));
            player.setFireTicks(fireTicks);
            player.setRemainingAir(remainingAir);
        }
        if (!parts.contains(Part.LOCATION)) {
            return CompletableFuture.completedFuture(true);
        }
        Location target = location();
        if (target == null) {
            return CompletableFuture.completedFuture(false);
        }
        return player.teleportAsync(target);
    }

    @SuppressWarnings("deprecation")
    private static String effectName(PotionEffectType type) {
        if (keyedEffects()) {
            return type.getKey().toString();
        }
        return type.getName();
    }

    @SuppressWarnings("deprecation")
    private static PotionEffectType effectType(String name) {
        if (name.indexOf(':') >= 0 && keyedEffects()) {
            NamespacedKey key = NamespacedKey.fromString(name);
            return key == null ? null : PotionEffectType.getByKey(key);
        }
        return PotionEffectType.getByName(name.substring(name.indexOf(':') + 1));
    }

    private static boolean keyedEffects() {
        return !NixLib.isBootstrapped() || NixLib.get().capabilities().supportsKeyedEffects();
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] readBytes(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > in.available()) {
            throw new IllegalArgumentException("corrupt snapshot section");
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }
}
