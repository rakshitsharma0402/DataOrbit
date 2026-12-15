package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StrictUtf8ReaderTest {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte BAD = (byte) 0x80;
    private static final long FIELD_LIMIT = 1_000;

    @ParameterizedTest(name = "read {0} chars at a time")
    @ValueSource(ints = {1, 2, 3, 7, 8192})
    void decodesExactlyAndSkipsOnlyALeadingBom(int chunk) throws IOException {
        String text = "a,é\n😀\r\n﻿z";

        assertThat(readAll(concat(BOM, utf8(text)), chunk, FIELD_LIMIT)).isEqualTo(text);
    }

    @Test
    void anEmptyInputOrALoneBomIsEndOfStream() throws IOException {
        assertThat(readAll(new byte[0], 10, FIELD_LIMIT)).isEmpty();
        assertThat(readAll(BOM, 10, FIELD_LIMIT)).isEmpty();
    }

    @Test
    void aSecondBomIsData() throws IOException {
        assertThat(readAll(concat(BOM, concat(BOM, utf8("a"))), 8, FIELD_LIMIT)).isEqualTo("﻿a");
    }

    @ParameterizedTest(name = "read {0} chars at a time")
    @ValueSource(ints = {1, 4, 8192})
    void deliversValidTextFirstThenRejectsAtTheRecordsLine(int chunk) {
        byte[] bytes = concat(utf8("a\r\nb\rc\nd"), new byte[] {BAD, 'e'});
        StringBuilder before = new StringBuilder();

        assertRejected(() -> readInto(bytes, chunk, before), ValidationIssueCode.INVALID_ENCODING, 4);
        assertThat(before).hasToString("a\r\nb\rc\nd");
    }

    @Test
    void aBadByteInsideAMultiLineQuotedFieldIsReportedWhereTheRecordBegins() {
        byte[] bytes = concat(utf8("id,v\n1,\"x\r\ny\nz"), new byte[] {BAD, '"', '\n'});

        assertRejected(() -> readAll(bytes, 8192, FIELD_LIMIT), ValidationIssueCode.INVALID_ENCODING, 2);
    }

    @Test
    void aDoubledQuoteKeepsTheFieldQuoted() {
        byte[] bytes = concat(utf8("id,v\n1,\"a\"\"\nb"), new byte[] {BAD, '"'});

        assertRejected(() -> readAll(bytes, 8192, FIELD_LIMIT), ValidationIssueCode.INVALID_ENCODING, 2);
    }

    @Test
    void aBadByteStartingALineIsReportedAtThatLine() {
        assertRejected(() -> readAll(concat(utf8("a\nb\n"), new byte[] {BAD}), 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 3);
        assertRejected(() -> readAll(concat(utf8("a\r"), new byte[] {BAD}), 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 2);
        assertRejected(() -> readAll(concat(utf8("\"a\r\nb\"\r\n"), new byte[] {BAD}), 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 3);
        assertRejected(() -> readAll(new byte[] {BAD}, 64, FIELD_LIMIT), ValidationIssueCode.INVALID_ENCODING, 1);
    }

    @Test
    void aBadByteInLeadingWhitespaceIsReportedAtThatLine() {
        assertRejected(() -> readAll(concat(utf8("a\n\n  "), new byte[] {BAD}), 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 3);
    }

    @Test
    void aTruncatedSequenceAtTheEndIsMalformed() {
        assertRejected(() -> readAll(concat(utf8("x\ny"), new byte[] {(byte) 0xE2, (byte) 0x82}), 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 2);
    }

    @Test
    void anOverlongEncodingAndALoneSurrogateAreMalformed() {
        assertRejected(() -> readAll(new byte[] {'a', (byte) 0xC0, (byte) 0xAF}, 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 1);
        assertRejected(() -> readAll(new byte[] {(byte) 0xED, (byte) 0xA0, (byte) 0x80}, 64, FIELD_LIMIT),
                ValidationIssueCode.INVALID_ENCODING, 1);
    }

    @Test
    void theRejectionIsRepeatedOnEveryLaterRead() throws IOException {
        try (StrictUtf8Reader reader = reader(new byte[] {BAD}, FIELD_LIMIT)) {
            char[] buffer = new char[4];
            assertThatThrownBy(() -> reader.read(buffer, 0, 4)).isInstanceOf(RejectedInput.class);
            assertThatThrownBy(() -> reader.read(buffer, 0, 4)).isInstanceOf(RejectedInput.class);
        }
    }

    @ParameterizedTest(name = "read {0} chars at a time")
    @ValueSource(ints = {1, 3, 8192})
    void dropsWhitespaceOnlyLinesButKeepsTheirLineEndings(int chunk) throws IOException {
        String input = "a\n  \t \r\n\tb, c\n\n \r   ";

        assertThat(readAll(utf8(input), chunk, FIELD_LIMIT)).isEqualTo("a\n\r\n\tb, c\n\n\r");
    }

    @Test
    void keepsWhitespaceLinesInsideQuotes() throws IOException {
        String input = "id,v\n1,\"x\n   \n\t\"\n";

        assertThat(readAll(utf8(input), 8192, FIELD_LIMIT)).isEqualTo(input);
    }

    @Test
    void aWhitespaceOnlyLineLongerThanTheFieldLimitIsStillDropped() throws IOException {
        String input = "a\n" + " ".repeat(50_000) + "\r\nb";

        assertThat(readAll(utf8(input), 8192, 3)).isEqualTo("a\n\r\nb");
    }

    @Test
    void leadingWhitespaceUpToOneOverTheLimitIsReplayedForTheTokenizerToJudge() throws IOException {
        assertThat(readAll(utf8("a\n   x"), 1, 3)).isEqualTo("a\n   x");
        assertThat(readAll(utf8("a\n    ,x"), 1, 3)).isEqualTo("a\n    ,x");
    }

    @Test
    void longerLeadingWhitespaceFollowedByContentIsAFieldTooLarge() {
        StringBuilder before = new StringBuilder();

        assertRejected(() -> readInto(utf8("a\n\n     x\n"), 8192, before, 3), ValidationIssueCode.FIELD_TOO_LARGE, 3);
        assertThat(before).hasToString("a\n\n");
        assertRejected(() -> readAll(utf8(" ".repeat(10_000) + "\"q\""), 8192, 1_000),
                ValidationIssueCode.FIELD_TOO_LARGE, 1);
    }

    @Test
    void aFailingSourceIsNotARejection() {
        IOException diskError = new IOException("read failed");
        InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw diskError;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                throw diskError;
            }
        };

        assertThatThrownBy(() -> {
                    try (StrictUtf8Reader reader = new StrictUtf8Reader(failing, FIELD_LIMIT)) {
                        reader.read(new char[8], 0, 8);
                    }
                })
                .isSameAs(diskError);
    }

    @Test
    void closingTheReaderClosesTheSource() throws IOException {
        AtomicBoolean closed = new AtomicBoolean();
        InputStream source = new ByteArrayInputStream(utf8("a")) {
            @Override
            public void close() {
                closed.set(true);
            }
        };

        new StrictUtf8Reader(source, FIELD_LIMIT).close();

        assertThat(closed).isTrue();
    }

    @Test
    void rejectsAFieldLimitItCannotHold() {
        assertThatIllegalArgumentException().isThrownBy(() -> reader(new byte[0], 0));
        assertThatIllegalArgumentException().isThrownBy(() -> reader(new byte[0], Integer.MAX_VALUE));
    }

    private static void assertRejected(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ValidationIssueCode code, long line) {
        assertThatThrownBy(call).isInstanceOfSatisfying(RejectedInput.class, e -> {
            assertThat(e.code()).isEqualTo(code);
            assertThat(e.line()).isEqualTo(line);
        });
    }

    private static String readAll(byte[] bytes, int chunk, long fieldLimit) throws IOException {
        StringBuilder out = new StringBuilder();
        readInto(bytes, chunk, out, fieldLimit);
        return out.toString();
    }

    private static void readInto(byte[] bytes, int chunk, StringBuilder out) throws IOException {
        readInto(bytes, chunk, out, FIELD_LIMIT);
    }

    private static void readInto(byte[] bytes, int chunk, StringBuilder out, long fieldLimit) throws IOException {
        try (StrictUtf8Reader reader = reader(bytes, fieldLimit)) {
            char[] buffer = new char[chunk];
            int n;
            while ((n = reader.read(buffer, 0, chunk)) != -1) {
                assertThat(n).isPositive();
                out.append(buffer, 0, n);
            }
        }
    }

    private static StrictUtf8Reader reader(byte[] bytes, long fieldLimit) {
        return new StrictUtf8Reader(new ByteArrayInputStream(bytes), fieldLimit);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
