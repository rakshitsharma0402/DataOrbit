package io.github.rakshitsharma0402.dataorbit.app;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A valid CSV of exactly {@code size} bytes, produced as it is read and hashed on the way: a header,
 * then fixed-width rows {@code 0000000001,some name,123.45}, the last row narrowed to fit exactly.
 */
final class GeneratedCsv extends InputStream {
    private static final byte[] HEADER = "id,name,amount\n".getBytes(StandardCharsets.US_ASCII);
    private static final String TAIL = ",some name,123.45\n";
    private static final int ID_WIDTH = 10;
    private static final int ROW = ID_WIDTH + TAIL.length();

    private final long size;
    private final MessageDigest digest = newSha256();
    private final long fullRows;
    private final int lastIdWidth;
    private byte[] chunk = HEADER;
    private int position;
    private long row;
    private long produced;

    GeneratedCsv(long size) {
        this.size = size;
        long body = size - HEADER.length;
        long rows = body / ROW;
        long rest = body % ROW;
        if (rest > 0 && rest <= TAIL.length()) {
            rows--;
            rest += ROW;
        }
        this.fullRows = rows;
        this.lastIdWidth = (int) (rest == 0 ? 0 : rest - TAIL.length());
    }

    @Override
    public int read() {
        byte[] one = new byte[1];
        return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) {
        if (length == 0) {
            return 0;
        }
        int written = 0;
        while (written < length) {
            if (position == chunk.length && !nextChunk()) {
                break;
            }
            int n = Math.min(length - written, chunk.length - position);
            System.arraycopy(chunk, position, buffer, offset + written, n);
            digest.update(chunk, position, n);
            position += n;
            written += n;
        }
        produced += written;
        return written == 0 ? -1 : written;
    }

    private boolean nextChunk() {
        int width;
        if (row < fullRows) {
            width = ID_WIDTH;
        } else if (row == fullRows && lastIdWidth > 0) {
            width = lastIdWidth;
        } else {
            return false;
        }
        row++;
        String id = Long.toString(row);
        String padded = "0".repeat(Math.max(0, width - id.length())) + id.substring(Math.max(0, id.length() - width));
        chunk = (padded + TAIL).getBytes(StandardCharsets.US_ASCII);
        position = 0;
        return true;
    }

    long produced() {
        return produced;
    }

    String sha256() {
        if (produced != size) {
            throw new IllegalStateException("not fully read: " + produced + " of " + size);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
