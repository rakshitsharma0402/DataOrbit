package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The character layer in front of the CSV tokenizer (handbook chapter 08).
 *
 * <ul>
 *   <li><b>Strict UTF-8.</b> Malformed input is never replaced. The characters before it are
 *       delivered first; the next read throws {@link RejectedInput} with {@code INVALID_ENCODING}.
 *       One leading byte-order mark is skipped; a later one is ordinary data (U+FEFF).
 *   <li><b>Record lines.</b> It follows quote state by parity (every {@code "} toggles it; a doubled
 *       quote toggles twice) and so knows the one-based physical line where the current logical
 *       record began. An encoding error is reported at that line, also when the bad byte sits inside
 *       a multi-line quoted field. CR, LF and CRLF each end a physical line.
 *   <li><b>Ignorable lines.</b> A physical line outside quotes made only of spaces and tabs is
 *       dropped, except for its line ending, so the tokenizer sees an empty line: line numbers stay
 *       right, and the line never counts toward the record budget, however long it is. Leading
 *       whitespace is held back until the line proves to be content, then replayed unchanged. At
 *       most {@code maxFieldUtf16CodeUnits + 1} characters are held: a longer run followed by
 *       content starts a field that is too large, reported as {@code FIELD_TOO_LARGE}.
 *   <li><b>Leading comment lines</b> (only when the dialect allows them): before the first content
 *       line, a line starting with {@code #} is dropped except for its line ending, like a blank
 *       line, whatever its length. Once a content line has started, {@code #} is data.
 * </ul>
 *
 * <p>Quote parity differs from the tokenizer only after a quote inside an unquoted field, which the
 * tokenizer reports as malformed in that same field.
 */
final class StrictUtf8Reader extends Reader {

    private static final int BUFFER_SIZE = 8192;
    private static final char BOM = '﻿';

    private final InputStream in;
    private final int maxHeldWhitespace;
    private final boolean leadingCommentLines;
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    private final ByteBuffer bytes = ByteBuffer.allocate(BUFFER_SIZE).flip();
    private final CharBuffer decoded = CharBuffer.allocate(BUFFER_SIZE).flip();

    private boolean endOfBytes;
    private boolean endOfChars;
    private boolean malformedNext;
    private boolean firstChar = true;
    private RejectedInput rejected;

    private long physicalLine = 1;
    private long recordStartLine = 1;
    private boolean lastWasCr;
    private boolean inQuotes;
    private boolean atLineStart = true;
    /** No content line has started yet, so a {@code #} line is a comment (if allowed). */
    private boolean beforeContent = true;
    private boolean inComment;

    /** Leading whitespace of the current line, held until the line proves blank or content. */
    private char[] held = new char[64];
    private int heldCount;
    private boolean holding;
    private boolean heldOverflow;
    private int replayPosition;
    private int replayEnd;
    private boolean hasDeferred;
    private char deferred;

    StrictUtf8Reader(InputStream in, long maxFieldUtf16CodeUnits) {
        this(in, maxFieldUtf16CodeUnits, false);
    }

    StrictUtf8Reader(InputStream in, long maxFieldUtf16CodeUnits, boolean leadingCommentLines) {
        this.in = in;
        this.leadingCommentLines = leadingCommentLines;
        if (maxFieldUtf16CodeUnits < 1 || maxFieldUtf16CodeUnits >= Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maxFieldUtf16CodeUnits out of range");
        }
        this.maxHeldWhitespace = (int) maxFieldUtf16CodeUnits;
    }

    @Override
    public int read(char[] target, int offset, int length) throws IOException {
        if (rejected != null) {
            throw rejected;
        }
        if (length == 0) {
            return 0;
        }
        int written = 0;
        while (written < length) {
            if (replayPosition < replayEnd) {
                target[offset + written++] = held[replayPosition++];
                continue;
            }
            if (hasDeferred) {
                hasDeferred = false;
                target[offset + written++] = deferred;
                continue;
            }
            int copied = copyOrdinary(target, offset + written, length - written);
            if (copied > 0) {
                written += copied;
                continue;
            }
            int next = nextChar();
            if (next == -1) {
                break;
            }
            if (next == -2) {
                rejected = new RejectedInput(ValidationIssueCode.INVALID_ENCODING, currentRecordLine());
                break;
            }
            char c = (char) next;
            if (process(c)) {
                target[offset + written++] = c;
            }
            if (rejected != null) {
                break;
            }
        }
        if (written > 0) {
            return written;
        }
        if (rejected != null) {
            throw rejected;
        }
        return -1;
    }

    /**
     * The fast path of {@link #read}: copies already decoded characters that cannot change any state
     * but {@code lastWasCr}, which is everything but {@code "}, CR and LF in the middle of a line or
     * inside quotes, and stops before the first other character. {@link #process} would deliver each
     * of them unchanged and only clear {@code lastWasCr}.
     *
     * @return how many characters were copied; 0 sends the caller to the character-by-character path
     */
    private int copyOrdinary(char[] target, int offset, int length) {
        if (firstChar || inComment || !(inQuotes || !(atLineStart || holding)) || rejected != null) {
            return 0;
        }
        char[] chars = decoded.array();
        int position = decoded.position();
        int end = Math.min(decoded.limit(), position + length);
        int start = position;
        while (position < end) {
            char c = chars[position];
            if (c == '"' || c == '\r' || c == '\n') {
                break;
            }
            target[offset + position - start] = c;
            position++;
        }
        int copied = position - start;
        if (copied > 0) {
            decoded.position(position);
            lastWasCr = false;
        }
        return copied;
    }

    /**
     * Applies one input character to the line, quote and held-whitespace state.
     *
     * @return whether the character is to be delivered now; held characters, and a character
     *     deferred until held whitespace is replayed, are not
     */
    private boolean process(char c) {
        boolean terminator = c == '\r' || c == '\n';
        if (inComment) {
            if (terminator) {
                inComment = false;
                return deliverOutsideQuotes(c);
            }
            advanceLine(c);
            return false;
        }
        if (inQuotes) {
            if (c == '"') {
                inQuotes = false;
            }
            advanceLine(c);
            return true;
        }
        if (atLineStart) {
            if (terminator) {
                advanceLine(c);
                return true;
            }
            atLineStart = false;
            recordStartLine = physicalLine;
            if (c == '#' && beforeContent && leadingCommentLines) {
                inComment = true;
                advanceLine(c);
                return false;
            }
            if (c == ' ' || c == '\t') {
                holding = true;
                heldCount = 0;
                heldOverflow = false;
                hold(c);
                advanceLine(c);
                return false;
            }
            beforeContent = false;
        } else if (holding) {
            if (c == ' ' || c == '\t') {
                hold(c);
                advanceLine(c);
                return false;
            }
            holding = false;
            if (terminator) {
                // A whitespace-only line: drop the whitespace, keep the line ending.
                heldCount = 0;
                return deliverOutsideQuotes(c);
            }
            beforeContent = false;
            if (heldOverflow) {
                rejected = new RejectedInput(ValidationIssueCode.FIELD_TOO_LARGE, recordStartLine);
                return false;
            }
            replayPosition = 0;
            replayEnd = heldCount;
            heldCount = 0;
            deferred = c;
            hasDeferred = true;
            deliverOutsideQuotes(c);
            return false;
        }
        return deliverOutsideQuotes(c);
    }

    /** Updates quote and line state for a character outside quotes that will be delivered. */
    private boolean deliverOutsideQuotes(char c) {
        if (c == '"') {
            inQuotes = true;
        } else if (c == '\r' || c == '\n') {
            atLineStart = true;
        }
        advanceLine(c);
        return true;
    }

    private void hold(char c) {
        if (heldOverflow) {
            return;
        }
        if (heldCount > maxHeldWhitespace) {
            heldOverflow = true;
            return;
        }
        if (heldCount == held.length) {
            int grown = (int) Math.min((long) held.length * 2, (long) maxHeldWhitespace + 1);
            held = Arrays.copyOf(held, Math.max(grown, heldCount + 1));
        }
        held[heldCount++] = c;
    }

    private void advanceLine(char c) {
        if (c == '\r') {
            physicalLine++;
            lastWasCr = true;
        } else {
            if (c == '\n' && !lastWasCr) {
                physicalLine++;
            }
            lastWasCr = false;
        }
    }

    /** The line where the record containing the next character begins. */
    private long currentRecordLine() {
        return atLineStart && !inQuotes ? physicalLine : recordStartLine;
    }

    /**
     * The next decoded character, skipping one leading BOM.
     *
     * @return the character, {@code -1} at the end of input, or {@code -2} at malformed input
     */
    private int nextChar() throws IOException {
        while (!decoded.hasRemaining()) {
            if (malformedNext) {
                return -2;
            }
            if (endOfChars) {
                if (holding) {
                    // A whitespace-only last line without a line ending.
                    holding = false;
                    heldCount = 0;
                }
                return -1;
            }
            decodeMore();
        }
        char c = decoded.get();
        if (firstChar) {
            firstChar = false;
            if (c == BOM) {
                return nextChar();
            }
        }
        return c;
    }

    private void decodeMore() throws IOException {
        decoded.compact();
        try {
            while (decoded.position() == 0) {
                CoderResult result = decoder.decode(bytes, decoded, endOfBytes);
                if (result.isError()) {
                    malformedNext = true;
                    return;
                }
                if (result.isOverflow()) {
                    return;
                }
                if (endOfBytes) {
                    decoder.flush(decoded);
                    endOfChars = true;
                    return;
                }
                fill();
            }
        } finally {
            decoded.flip();
        }
    }

    private void fill() throws IOException {
        bytes.compact();
        try {
            int n = in.read(bytes.array(), bytes.position(), bytes.remaining());
            if (n == -1) {
                endOfBytes = true;
            } else {
                bytes.position(bytes.position() + n);
            }
        } finally {
            bytes.flip();
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
