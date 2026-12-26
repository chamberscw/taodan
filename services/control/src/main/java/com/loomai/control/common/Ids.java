package com.loomai.control.common;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

/** Application-side UUIDv7 and BINARY(16) conversion. */
public final class Ids {
    private static final SecureRandom RNG = new SecureRandom();

    private Ids() {}

    public static UUID uuidv7() {
        byte[] b = new byte[16];
        long ts = System.currentTimeMillis() & 0xFFFFFFFFFFFFL;
        b[0] = (byte) (ts >>> 40);
        b[1] = (byte) (ts >>> 32);
        b[2] = (byte) (ts >>> 24);
        b[3] = (byte) (ts >>> 16);
        b[4] = (byte) (ts >>> 8);
        b[5] = (byte) ts;
        byte[] random = new byte[10];
        RNG.nextBytes(random);
        System.arraycopy(random, 0, b, 6, 10);
        b[6] = (byte) ((b[6] & 0x0F) | 0x70); // version 7
        b[8] = (byte) ((b[8] & 0x3F) | 0x80); // RFC 4122 variant
        return fromBytes(b);
    }

    public static byte[] binary(UUID id) {
        ByteBuffer bb = ByteBuffer.allocate(16);
        bb.putLong(id.getMostSignificantBits());
        bb.putLong(id.getLeastSignificantBits());
        return bb.array();
    }

    public static UUID fromBytes(byte[] bytes) {
        ByteBuffer bb = ByteBuffer.wrap(bytes);
        return new UUID(bb.getLong(), bb.getLong());
    }

    public static String text(byte[] bytes) {
        return fromBytes(bytes).toString();
    }

    public static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
