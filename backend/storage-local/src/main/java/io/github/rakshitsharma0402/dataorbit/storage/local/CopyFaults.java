package io.github.rakshitsharma0402.dataorbit.storage.local;

import java.io.IOException;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Path;

/**
 * Test seam for failure injection in {@link VerifiedCopy} (handbook chapter 29). Production code
 * uses {@link #NONE}; only tests in this package supply another implementation, through a
 * package-private constructor. There is no production flag.
 */
interface CopyFaults {

    /** No faults: the production behaviour. */
    CopyFaults NONE = new CopyFaults() {};

    /** Wraps the destination channel, for example to fail part-way through a write. */
    default WritableByteChannel wrapDestination(WritableByteChannel destination) {
        return destination;
    }

    /** Runs after the temporary copy is written and closed, before it is verified. */
    default void beforeVerify(Path temporaryCopy) throws IOException {}
}
