package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Shared adapter layer, identical for both candidates: strict UTF-8 decoding with one optional leading
 * BOM (handbook chapter 08).
 *
 * <p>Malformed input is never replaced. The characters decoded before it are delivered first; the
 * next read throws {@link EncodingFailure} carrying the physical line of the bad byte (CR, LF and CRLF
 * each end a line). A BOM anywhere but the very start is ordinary data (U+FEFF).
 */
public final class StrictUtf8Reader extends Reader {

    /** Malformed UTF-8 at a known physical line. */
    public static final class EncodingFailure extends IOException {
        private final long line;

        EncodingFailure(long line) {
            super("malformed UTF-8 on line " + line);
            this.line = line;
        }

        public long line() {
            return line;
        }
    }

    private static final int BUFFER_BYTES = 8192;

    private final InputStream in;
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    private final ByteBuffer bytes = ByteBuffer.allocate(BUFFER_BYTES).flip();
    /** Holds a surrogate pair when the caller's buffer has room for only one char. */
    private final CharBuffer spill = CharBuffer.allocate(2).flip();
    private boolean endOfInput;
    private boolean flushed;
    private boolean bomChecked;
    private long line = 1;
    private boolean lastWasCr;
    private EncodingFailure pending;

    public StrictUtf8Reader(InputStream in) {
        this.in = in;
    }

    @Override
    public int read(char[] target, int offset, int length) throws IOException {
        if (pending != null) {
            throw pending;
        }
        if (length == 0) {
            return 0;
        }
        if (!bomChecked) {
            skipLeadingBom();
        }
        CharBuffer out = CharBuffer.wrap(target, offset, length);
        if (spill.hasRemaining()) {
            out.put(spill.get());
            return 1;
        }
        while (out.position() == offset) {
            if (flushed) {
                return -1;
            }
            int before = out.position();
            CoderResult result = decoder.decode(bytes, out, endOfInput);
            countLines(target, before, out.position());
            if (result.isError()) {
                pending = new EncodingFailure(line);
                if (out.position() > offset) {
                    break;
                }
                throw pending;
            }
            if (result.isOverflow()) {
                if (out.position() == offset) {
                    // The next character is a surrogate pair and the caller asked for one char.
                    spill.clear();
                    decoder.decode(bytes, spill, endOfInput);
                    spill.flip();
                    countLines(spill.array(), 0, spill.limit());
                    out.put(spill.get());
                }
                break;
            }
            if (endOfInput) {
                int beforeFlush = out.position();
                decoder.flush(out);
                countLines(target, beforeFlush, out.position());
                flushed = true;
                break;
            }
            fill();
        }
        int produced = out.position() - offset;
        return produced == 0 ? -1 : produced;
    }

    private void skipLeadingBom() throws IOException {
        while (bytes.remaining() < 3 && !endOfInput) {
            fill();
        }
        if (bytes.remaining() >= 3
                && (bytes.get(bytes.position()) & 0xff) == 0xEF
                && (bytes.get(bytes.position() + 1) & 0xff) == 0xBB
                && (bytes.get(bytes.position() + 2) & 0xff) == 0xBF) {
            bytes.position(bytes.position() + 3);
        }
        bomChecked = true;
    }

    private void fill() throws IOException {
        bytes.compact();
        int n = in.read(bytes.array(), bytes.position(), bytes.remaining());
        if (n == -1) {
            endOfInput = true;
        } else {
            bytes.position(bytes.position() + n);
        }
        bytes.flip();
    }

    private void countLines(char[] chars, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = chars[i];
            if (c == '\r') {
                line++;
                lastWasCr = true;
            } else {
                if (c == '\n' && !lastWasCr) {
                    line++;
                }
                lastWasCr = false;
            }
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
