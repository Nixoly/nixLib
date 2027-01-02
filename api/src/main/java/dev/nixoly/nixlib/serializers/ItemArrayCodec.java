package dev.nixoly.nixlib.serializers;

import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;

public final class ItemArrayCodec {

    private static final int MAGIC = 0x4E49;
    private static final byte FORMAT_NBT = 1;
    private static final byte FORMAT_OBJECT = 2;
    private static final byte COUNTED = 0x10;
    private static final int LARGEST_STACK = 99;
    private static final int MAX_SLOTS = 1 << 16;
    private static final int MAX_ITEM_BYTES = 16 << 20;
    private static final boolean NATIVE = hasNativeBytes();

    private ItemArrayCodec() {
    }

    public static boolean nativeBytes() {
        return NATIVE;
    }

    public static ItemStack[] snapshot(ItemStack[] items) {
        ItemStack[] copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            ItemStack item = items[i];
            if (!empty(item)) {
                copy[i] = item.clone();
            }
        }
        return copy;
    }

    public static int filled(ItemStack[] items) {
        int count = 0;
        for (ItemStack item : items) {
            if (!empty(item)) {
                count++;
            }
        }
        return count;
    }

    public static byte[] encode(ItemStack[] items) {
        if (items.length > MAX_SLOTS) {
            throw new IllegalArgumentException("too many slots: " + items.length);
        }
        byte format = NATIVE ? FORMAT_NBT : FORMAT_OBJECT;
        boolean counted = hasLargeStack(items);
        int count = filled(items);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + count * 192);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeShort(MAGIC);
            out.writeByte(counted ? format | COUNTED : format);
            writeVarInt(out, items.length);
            writeVarInt(out, count);
            for (int slot = 0; slot < items.length; slot++) {
                ItemStack item = items[slot];
                if (empty(item)) {
                    continue;
                }
                byte[] data = encodeItem(counted ? single(item) : item, format);
                writeVarInt(out, slot);
                if (counted) {
                    writeVarInt(out, item.getAmount());
                }
                writeVarInt(out, data.length);
                out.write(data);
            }
        } catch (IOException e) {
            throw new IllegalStateException("failed to encode items", e);
        }
        return bytes.toByteArray();
    }

    public static ItemStack[] decode(byte[] data) {
        if (!isEncoded(data)) {
            throw new IllegalArgumentException("not an item array");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            in.readUnsignedShort();
            byte header = in.readByte();
            boolean counted = (header & COUNTED) != 0;
            byte format = (byte) (header & ~COUNTED);
            if (format != FORMAT_NBT && format != FORMAT_OBJECT) {
                throw new IllegalArgumentException("unknown item format " + header);
            }
            int size = readVarInt(in);
            int count = readVarInt(in);
            if (size < 0 || size > MAX_SLOTS || count < 0 || count > size) {
                throw new IllegalArgumentException("corrupt item array header");
            }
            ItemStack[] items = new ItemStack[size];
            for (int i = 0; i < count; i++) {
                int slot = readVarInt(in);
                int amount = counted ? readVarInt(in) : 1;
                int length = readVarInt(in);
                if (slot < 0 || slot >= size || amount <= 0 || length <= 0 || length > MAX_ITEM_BYTES || length > in.available()) {
                    throw new IllegalArgumentException("corrupt item entry at " + i);
                }
                byte[] item = new byte[length];
                in.readFully(item);
                items[slot] = decodeItem(item, format);
                if (counted) {
                    items[slot].setAmount(amount);
                }
            }
            return items;
        } catch (IOException e) {
            throw new IllegalArgumentException("failed to decode items", e);
        }
    }

    public static boolean isEncoded(byte[] data) {
        return data != null && data.length >= 3 && ((data[0] & 0xFF) << 8 | (data[1] & 0xFF)) == MAGIC;
    }

    public static byte[] encodeItem(ItemStack item) {
        return encodeItem(item, NATIVE ? FORMAT_NBT : FORMAT_OBJECT);
    }

    public static ItemStack decodeItem(byte[] data) {
        if (data != null && data.length > 1 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
            return decodeItem(data, FORMAT_NBT);
        }
        return decodeItem(data, FORMAT_OBJECT);
    }

    public static long checksum(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        return (crc.getValue() << 32) | (data.length & 0xFFFFFFFFL);
    }

    private static byte[] encodeItem(ItemStack item, byte format) {
        if (format == FORMAT_NBT) {
            return item.serializeAsBytes();
        }
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(item);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("failed to encode item", e);
        }
    }

    private static ItemStack decodeItem(byte[] data, byte format) {
        if (format == FORMAT_NBT) {
            if (!NATIVE) {
                throw new IllegalStateException("this server cannot read NBT item data");
            }
            return ItemStack.deserializeBytes(data);
        }
        try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(data))) {
            in.setObjectInputFilter(ItemStackSerializer.FILTER);
            Object read = in.readObject();
            if (!(read instanceof ItemStack item)) {
                throw new IllegalArgumentException("entry is not an item");
            }
            return item;
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalArgumentException("failed to decode item", e);
        }
    }

    private static boolean hasLargeStack(ItemStack[] items) {
        for (ItemStack item : items) {
            if (!empty(item) && item.getAmount() > LARGEST_STACK) {
                return true;
            }
        }
        return false;
    }

    private static ItemStack single(ItemStack item) {
        ItemStack one = item.clone();
        one.setAmount(1);
        return one;
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() <= 0;
    }

    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new IOException("varint too long");
    }

    private static boolean hasNativeBytes() {
        try {
            ItemStack.class.getMethod("serializeAsBytes");
            ItemStack.class.getMethod("deserializeBytes", byte[].class);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }
}
