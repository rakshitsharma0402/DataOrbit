package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.UUID;

/** Valid sample values shared by the contract tests. */
final class Fixtures {

    /** SHA-256 of the empty input. */
    static final String SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    static final String OTHER_SHA256 = "a".repeat(64);

    static final UUID DATASET_ID = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");

    static final UUID ATTEMPT_ID = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");

    static final StorageReference STAGED =
            new StorageReference("local", "staging/" + DATASET_ID + "/" + ATTEMPT_ID + ".csv");

    static final StorageReference HOT = new StorageReference("local", "hot/" + DATASET_ID + ".csv");

    static final StorageReference QUARANTINED =
            new StorageReference("local", "quarantine/" + DATASET_ID + ".csv");

    private Fixtures() {}
}
