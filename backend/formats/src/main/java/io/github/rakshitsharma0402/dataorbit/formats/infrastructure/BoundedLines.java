package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Splits a byte stream into lines (LF, CRLF or CR) holding at most {@code maxLineBytes} bytes of one
 * line in memory. A longer line is consumed to its end and reported as too long, without its bytes.
 */
final class BoundedLines {

    /** One line: its number, and its bytes unless it was too long (valid until the next call). */
    record Line(long number, byte[] bytes, int length, boolean tooLong) {

        boolean blank() {
            for (int i = 0; i < length; i++) {
                byte b = bytes[i];
                if (b != ' ' && b != '\t') {
                    return false;
                }
            }
            return true;
        }
    }

    private static final int CHUNK = 8192;

    private final InputStream in;
    private final int maxLineBytes;
    private final byte[] chunk = new byte[CHUNK];
    private int position;
    private int limit;
    private boolean end;
    private boolean pendingLf;
    private byte[] line = new byte[256];
    private long number;

    BoundedLines(InputStream in, long maxLineBytes) {
        this.in = in;
        this.maxLineBytes = (int) Math.min(maxLineBytes, Integer.MAX_VALUE - 8);
    }

    /** The next line, or {@code null} at the end of the stream. */
    Line next() throws IOException {
        int length = 0;
        boolean tooLong = false;
        boolean any = false;
        while (true) {
            if (position == limit) {
                if (end || !fill()) {
                    if (!any) {
                        return null;
                    }
                    number++;
                    return new Line(number, line, tooLong ? 0 : length, tooLong);
                }
            }
            byte b = chunk[position++];
            if (pendingLf) {
                pendingLf = false;
                if (b == '\n') {
                    continue; // the LF of a CRLF
                }
            }
            any = true;
            if (b == '\n' || b == '\r') {
                pendingLf = b == '\r';
                number++;
                return new Line(number, line, tooLong ? 0 : length, tooLong);
            }
            if (tooLong) {
                continue;
            }
            if (length == maxLineBytes) {
                tooLong = true;
                continue;
            }
            if (length == line.length) {
                line = Arrays.copyOf(line, (int) Math.min((long) line.length * 2, maxLineBytes));
            }
            line[length++] = b;
        }
    }

    private boolean fill() throws IOException {
        int n = in.read(chunk, 0, CHUNK);
        if (n <= 0) {
            end = n < 0;
            if (n == 0) {
                return fill();
            }
            return false;
        }
        position = 0;
        limit = n;
        return true;
    }
}
