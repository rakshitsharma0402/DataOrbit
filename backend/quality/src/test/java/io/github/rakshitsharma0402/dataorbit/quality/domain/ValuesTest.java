package io.github.rakshitsharma0402.dataorbit.quality.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ValuesTest {

    @Test
    void thePlainDecimalPathGivesExactlyWhatTheGeneralParserGives() {
        List<String> samples = new ArrayList<>(List.of("0", "-0", "+7", "007", "5.", ".5", "-.50", "123.45",
                "999999999999999999", "-999999999999999999", "1234567890.12345678"));
        Random random = new Random(7);
        String alphabet = "0123456789.-+";
        for (int n = 0; n < 200_000; n++) {
            StringBuilder text = new StringBuilder();
            int length = 1 + random.nextInt(20);
            for (int i = 0; i < length; i++) {
                text.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            samples.add(text.toString());
        }
        int fast = 0;
        for (String text : samples) {
            BigDecimal plain = Values.plainDecimal(text);
            if (plain != null) {
                fast++;
                // equals compares the unscaled value and the scale, so 1.50 and 1.5 differ.
                assertThat(plain).as(text).isEqualTo(new BigDecimal(text));
            }
        }
        assertThat(fast).isGreaterThan(1000);
        assertThat(Values.plainDecimal("1e5")).isNull();
        assertThat(Values.plainDecimal("1234567890123456789")).isNull();
        assertThat(Values.plainDecimal("1.2.3")).isNull();
        assertThat(Values.number("1e5")).isEqualTo(new BigDecimal("1e5"));
        assertThat(Values.number(" 2.50 ")).isEqualTo(new BigDecimal("2.50"));
        assertThat(Values.number("abc")).isNull();
    }
}
