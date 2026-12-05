package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Optional;
import java.util.UUID;

/**
 * Read-only views of committed PostgreSQL state (handbook chapters 12 and 15). Nothing here changes
 * anything, and nothing returns a storage reference except {@link #storedDataset}, for the download
 * adapter.
 */
public interface StatusQueries {

    /** The dataset's current status, if it exists. */
    Optional<DatasetStatus> status(UUID datasetId);

    /** The dataset inventory, newest first. */
    Page<DatasetView> datasets(PageRequest page);

    /** One dataset, if it exists. */
    Optional<DatasetView> dataset(UUID datasetId);

    /**
     * The dataset's jobs, oldest first, including every earlier attempt.
     *
     * @throws DatasetNotFoundException if the dataset does not exist
     */
    Page<ProcessingJob> jobs(UUID datasetId, PageRequest page);

    /**
     * The dataset's events in commit order, upload and job events together.
     *
     * @throws DatasetNotFoundException if the dataset does not exist
     */
    Page<ProcessingEvent> events(UUID datasetId, PageRequest page);

    /**
     * The dataset's stored valid file, the only kind that may be downloaded (API-02).
     *
     * @throws DatasetNotFoundException if the dataset does not exist
     * @throws DatasetNotDownloadableException if it is not STORED
     */
    StoredDataset storedDataset(UUID datasetId);
}
