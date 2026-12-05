package io.github.rakshitsharma0402.dataorbit.app.api;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonRawValue;

import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetStatus;
import io.github.rakshitsharma0402.dataorbit.status.DatasetView;
import io.github.rakshitsharma0402.dataorbit.status.Disposition;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.Page;
import io.github.rakshitsharma0402.dataorbit.status.PageRequest;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingEvent;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.StatusQueries;
import io.github.rakshitsharma0402.dataorbit.status.StoredDataset;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The read-only dataset endpoints and download (handbook chapters 12 and 15). Everything comes from
 * committed PostgreSQL state; no storage reference, owner or local path is ever returned. Paged
 * reads take bounded {@code page} and {@code size} parameters.
 */
@RestController
@RequestMapping(path = "/api/v1/datasets", produces = MediaType.APPLICATION_JSON_VALUE)
class DatasetController {

    private static final MediaType TEXT_CSV = MediaType.parseMediaType("text/csv");

    private final StatusQueries status;
    private final StorageService storage;

    DatasetController(StatusQueries status, StorageService storage) {
        this.status = status;
        this.storage = storage;
    }

    @GetMapping
    PageResponse<DatasetResponse> datasets(@RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size) {
        return PageResponse.of(status.datasets(pageRequest(page, size)), DatasetResponse::of);
    }

    @GetMapping("/{datasetId}")
    DatasetResponse dataset(@PathVariable("datasetId") String datasetId) {
        UUID id = UploadController.parseId(datasetId);
        return DatasetResponse.of(status.dataset(id).orElseThrow(() -> new DatasetNotFoundException(id)));
    }

    @GetMapping("/{datasetId}/status")
    StatusResponse status(@PathVariable("datasetId") String datasetId) {
        UUID id = UploadController.parseId(datasetId);
        return StatusResponse.of(status.status(id).orElseThrow(() -> new DatasetNotFoundException(id)));
    }

    @GetMapping("/{datasetId}/jobs")
    PageResponse<JobResponse> jobs(@PathVariable("datasetId") String datasetId,
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size) {
        UUID id = UploadController.parseId(datasetId);
        return PageResponse.of(status.jobs(id, pageRequest(page, size)), JobResponse::of);
    }

    @GetMapping("/{datasetId}/events")
    PageResponse<EventResponse> events(@PathVariable("datasetId") String datasetId,
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size) {
        UUID id = UploadController.parseId(datasetId);
        return PageResponse.of(status.events(id, pageRequest(page, size)), EventResponse::of);
    }

    /**
     * Streams a STORED dataset's retained bytes (API-02). The object is opened, and its size checked
     * against the record, before any header is written, so a failure still gets the error envelope.
     * The stream is closed on success, on a client abort and on error.
     */
    @GetMapping(path = "/{datasetId}/download", produces = {"text/csv", MediaType.APPLICATION_JSON_VALUE})
    void download(@PathVariable("datasetId") String datasetId, HttpServletResponse response) throws IOException {
        StoredDataset stored = status.storedDataset(UploadController.parseId(datasetId));
        StorageReference reference = new StorageReference(stored.retained().provider(), stored.retained().objectKey());
        try (StorageReadResult file = storage.open(new StorageReadRequest(reference))) {
            if (file.sizeBytes() != stored.sizeBytes()) {
                throw new IllegalStateException("the retained object's size does not match the recorded size");
            }
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType(TEXT_CSV.toString());
            response.setContentLengthLong(stored.sizeBytes());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(stored.safeFilename(), StandardCharsets.UTF_8).build().toString());
            response.setHeader("X-Content-Type-Options", "nosniff");
            OutputStream out = response.getOutputStream();
            file.stream().transferTo(out);
            out.flush();
        }
    }

    /** {@code page} defaults to 0 and {@code size} to 20; anything malformed or out of range is 400. */
    private static PageRequest pageRequest(String page, String size) {
        try {
            return new PageRequest(
                    page == null ? 0 : Integer.parseInt(page),
                    size == null ? PageRequest.DEFAULT_SIZE : Integer.parseInt(size));
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException(e);
        }
    }

    /** A page of items with explicit metadata. */
    record PageResponse<T>(List<T> items, int page, int size, long totalItems, long totalPages) {
        static <S, T> PageResponse<T> of(Page<S> page, Function<S, T> mapper) {
            return new PageResponse<>(page.items().stream().map(mapper).toList(), page.page(), page.size(),
                    page.totalItems(), page.totalPages());
        }
    }

    /** Current status for polling; null fields are sent as null. */
    record StatusResponse(UUID datasetId, UploadState uploadState, Disposition disposition, UUID jobId,
            JobState jobState, RetentionTier storageTier, String currentStep, String lastError, boolean cleanupPending) {
        static StatusResponse of(DatasetStatus s) {
            return new StatusResponse(s.datasetId(), s.uploadState(), s.disposition(), s.jobId(), s.jobState(),
                    s.storageTier(), s.currentStep(), s.lastError(), s.cleanupPending());
        }
    }

    /** A dataset in the inventory or detail view. */
    record DatasetResponse(UUID datasetId, String originalFilename, String safeFilename, long declaredSizeBytes,
            Long sizeBytes, String sha256Checksum, UploadState uploadState, Disposition disposition,
            RetentionTier storageTier, Instant quarantineExpiresAt, Instant createdAt, Instant updatedAt) {
        static DatasetResponse of(DatasetView d) {
            return new DatasetResponse(d.datasetId(), d.originalFilename(), d.safeFilename(), d.declaredSizeBytes(),
                    d.sizeBytes(), d.sha256(), d.uploadState(), d.disposition(), d.storageTier(),
                    d.quarantineExpiresAt(), d.createdAt(), d.updatedAt());
        }
    }

    /** One processing attempt; the run owner stays internal. */
    record JobResponse(UUID jobId, UUID datasetId, JobState state, RetentionTier storageTier, Long classifiedSizeBytes,
            UUID policyId, String diagnostic, Instant createdAt, Instant updatedAt, Instant finishedAt) {
        static JobResponse of(ProcessingJob j) {
            return new JobResponse(j.jobId(), j.datasetId(), j.state(),
                    j.provenance() == null ? null : j.provenance().tier(),
                    j.provenance() == null ? null : j.provenance().sizeBytes(),
                    j.provenance() == null ? null : j.provenance().policyId(),
                    j.safeDiagnostic(), j.createdAt(), j.updatedAt(), j.finishedAt());
        }
    }

    /** One event; its payload is the stored safe JSON object, passed through as JSON. */
    record EventResponse(UUID eventId, long sequence, UUID jobId, String type, Instant occurredAt,
            @JsonRawValue String payload) {
        static EventResponse of(ProcessingEvent e) {
            return new EventResponse(e.eventId(), e.sequence(), e.jobId(), e.type(), e.occurredAt(), e.payloadJson());
        }
    }
}
