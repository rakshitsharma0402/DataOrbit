package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.experiment.csv.StrictUtf8Reader.EncodingFailure;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The shared decoding layer must be right before either candidate can be judged. */
class StrictUtf8ReaderTest {

    @ParameterizedTest(name = "read {0} chars at a time")
    @ValueSource(ints = {1, 2, 3, 7, 8192})
    void decodesExactlyAndSkipsOnlyALeadingBom(int chunk) throws IOException {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        String text = "a,é\n😀\r\n﻿z";
        byte[] bytes = concat(bom, text.getBytes(StandardCharsets.UTF_8));

        assertThat(readAll(bytes, chunk)).isEqualTo(text);
    }

    @Test
    void anEmptyInputIsEndOfStream() throws IOException {
        assertThat(readAll(new byte[0], 10)).isEmpty();
        assertThat(readAll(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, 10)).isEmpty();
    }

    @ParameterizedTest(name = "read {0} chars at a time")
    @ValueSource(ints = {1, 4, 8192})
    void deliversValidTextFirstThenReportsTheLineOfTheBadByte(int chunk) throws IOException {
        byte[] bytes = concat("a\r\nb\rc\nd".getBytes(StandardCharsets.UTF_8), new byte[] {(byte) 0x80, 'e'});
        StringBuilder before = new StringBuilder();

        assertThatThrownBy(() -> {
                    try (StrictUtf8Reader reader = new StrictUtf8Reader(new ByteArrayInputStream(bytes))) {
                        char[] buf = new char[chunk];
                        int n;
                        while ((n = reader.read(buf, 0, chunk)) != -1) {
                            before.append(buf, 0, n);
                        }
                    }
                })
                .isInstanceOfSatisfying(EncodingFailure.class, e -> assertThat(e.line()).isEqualTo(4));
        assertThat(before).hasToString("a\r\nb\rc\nd");
    }

    @Test
    void aTruncatedSequenceAtTheEndIsMalformed() {
        byte[] bytes = concat("x\ny".getBytes(StandardCharsets.UTF_8), new byte[] {(byte) 0xE2, (byte) 0x82});

        assertThatThrownBy(() -> readAll(bytes, 64))
                .isInstanceOfSatisfying(EncodingFailure.class, e -> assertThat(e.line()).isEqualTo(2));
    }

    @Test
    void anOverlongEncodingIsMalformed() {
        assertThatThrownBy(() -> readAll(new byte[] {'a', (byte) 0xC0, (byte) 0xAF}, 64))
                .isInstanceOf(EncodingFailure.class);
    }

    private static String readAll(byte[] bytes, int chunk) throws IOException {
        StringBuilder out = new StringBuilder();
        try (StrictUtf8Reader reader = new StrictUtf8Reader(new ByteArrayInputStream(bytes))) {
            char[] buf = new char[chunk];
            int n;
            while ((n = reader.read(buf, 0, chunk)) != -1) {
                out.append(buf, 0, n);
            }
        }
        return out.toString();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
