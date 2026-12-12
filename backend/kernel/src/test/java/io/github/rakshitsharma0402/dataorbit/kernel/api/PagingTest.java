package io.github.rakshitsharma0402.dataorbit.kernel.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class PagingTest {

    @Test
    void sizeIsBetweenOneAndTwoHundred() {
        assertThat(new PageRequest(0, 200).size()).isEqualTo(200);
        assertThatThrownBy(() -> new PageRequest(0, 201)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageRequest(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PageRequest(-1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThat(PageRequest.first()).isEqualTo(new PageRequest(0, 50));
    }

    @Test
    void offsetDoesNotOverflowForLargePageNumbers() {
        assertThat(new PageRequest(Integer.MAX_VALUE, 200).offset()).isEqualTo(Integer.MAX_VALUE * 200L);
    }

    @Test
    void pageMetadataCountsPagesFromTheTotal() {
        Page<String> page = Page.of(List.of("a", "b"), new PageRequest(1, 2), 5);
        assertThat(page.page()).isEqualTo(new Page.Metadata(1, 2, 5, 3));
        assertThat(Page.of(List.of(), new PageRequest(0, 50), 0).page().totalPages()).isZero();
        assertThat(page.map(String::length).items()).containsExactly(1, 1);
    }
}
