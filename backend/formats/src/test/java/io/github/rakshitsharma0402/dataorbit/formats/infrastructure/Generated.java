package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** An input generated as it is read: a head, a body repeated up to a size, a tail. Nothing is stored. */
final class Generated extends InputStream {

    private final byte[] head;
    private final byte[] body;
    private final byte[] tail;
    private final long bodyBytes;
    private long position;
    private boolean closed;

    private Generated(String head, String body, long bodyBytes, String tail) {
        this.head = head.getBytes(StandardCharsets.UTF_8);
        this.body = body.getBytes(StandardCharsets.UTF_8);
        this.tail = tail.getBytes(StandardCharsets.UTF_8);
        this.bodyBytes = this.body.length == 0 ? 0 : bodyBytes / this.body.length * this.body.length;
    }

    /** {@code head}, then whole repetitions of {@code body} up to {@code bodyBytes}, then {@code tail}. */
    static Generated of(String head, String body, long bodyBytes, String tail) {
        return new Generated(head, body, bodyBytes, tail);
    }

    long size() {
        return head.length + bodyBytes + tail.length;
    }

    boolean closed() {
        return closed;
    }

    @Override
    public int read() {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) {
        if (position >= size()) {
            return -1;
        }
        int n = 0;
        while (n < len && position < size()) {
            b[off + n++] = byteAt(position++);
        }
        return n;
    }

    private byte byteAt(long p) {
        if (p < head.length) {
            return head[(int) p];
        }
        p -= head.length;
        if (p < bodyBytes) {
            return body[(int) (p % body.length)];
        }
        return tail[(int) (p - bodyBytes)];
    }

    @Override
    public void close() {
        closed = true;
    }
}
