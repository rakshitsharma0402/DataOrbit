package io.github.rakshitsharma0402.dataorbit.storage.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class StorageExceptionTest {

    @Test
    void isAnIoExceptionCarryingItsReason() {
        IOException cause = new IOException("disk");
        StorageException e = new StorageException(StorageFailure.OBJECT_ALREADY_EXISTS, "exists", cause);

        assertThat(e).isInstanceOf(IOException.class).hasMessage("exists").hasCause(cause);
        assertThat(e.failure()).isEqualTo(StorageFailure.OBJECT_ALREADY_EXISTS);
        assertThat(new StorageException(StorageFailure.SIZE_LIMIT_EXCEEDED, "too big").failure())
                .isEqualTo(StorageFailure.SIZE_LIMIT_EXCEEDED);
    }

    @Test
    void requiresAReason() {
        assertThatThrownBy(() -> new StorageException(null, "x")).hasMessage("failure");
    }

    @Test
    void hasTheReasonsKnownSoFar() {
        assertThat(StorageFailure.values())
                .containsExactly(
                        StorageFailure.OBJECT_KEY_REJECTED,
                        StorageFailure.SIZE_LIMIT_EXCEEDED,
                        StorageFailure.OBJECT_ALREADY_EXISTS,
                        StorageFailure.OBJECT_NOT_FOUND,
                        StorageFailure.READ_FAILED,
                        StorageFailure.CHECKSUM_MISMATCH);
    }
}
