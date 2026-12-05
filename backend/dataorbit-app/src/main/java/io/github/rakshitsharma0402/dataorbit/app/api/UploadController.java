package io.github.rakshitsharma0402.dataorbit.app.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.github.rakshitsharma0402.dataorbit.ingestion.IngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadInitializationRequest;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadRequest;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadResult;

/**
 * Initialize and Upload over HTTP (handbook chapters 07 and 15). Controllers check the request's
 * shape and delegate; outcomes become stable responses in {@link ApiErrorHandler}.
 *
 * <p>The upload body is the raw CSV, streamed straight from the servlet input stream into Ingestion:
 * no multipart parsing, no buffering of the whole file. The storage reference is never returned.
 */
@RestController
@RequestMapping(path = "/api/v1/uploads", produces = MediaType.APPLICATION_JSON_VALUE)
class UploadController {

    private static final MediaType TEXT_CSV = MediaType.parseMediaType("text/csv");

    private final IngestionService ingestion;

    UploadController(IngestionService ingestion) {
        this.ingestion = ingestion;
    }

    @PostMapping(path = "/initialize", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    InitializeResponse initialize(@RequestBody InitializeRequest body) {
        if (body == null || body.originalFilename() == null || body.declaredSizeBytes() == null) {
            throw new InvalidRequestException();
        }
        UploadInitializationRequest request;
        try {
            request = new UploadInitializationRequest(body.originalFilename(), body.declaredSizeBytes());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException(e);
        }
        return new InitializeResponse(ingestion.initialize(request).datasetId());
    }

    @PutMapping(path = "/{datasetId}/content")
    UploadResponse content(@PathVariable("datasetId") String datasetId, HttpServletRequest request) throws IOException {
        UUID id = parseId(datasetId);
        requireCsv(request.getContentType());
        try (InputStream body = request.getInputStream()) {
            UploadResult result = ingestion.upload(new UploadRequest(id), body);
            return new UploadResponse(result.datasetId(), result.safeFilename(), result.sizeBytes(), result.sha256Checksum());
        }
    }

    /** A canonical UUID path segment, or 400. */
    static UUID parseId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) {
                throw new IllegalArgumentException("not a canonical UUID");
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException(e);
        }
    }

    /** {@code text/csv}, with or without parameters such as a charset; anything else is refused. */
    private static void requireCsv(String contentType) {
        if (contentType == null) {
            throw new UnsupportedUploadTypeException();
        }
        try {
            MediaType type = MediaType.parseMediaType(contentType);
            if (!type.equalsTypeAndSubtype(TEXT_CSV)) {
                throw new UnsupportedUploadTypeException();
            }
        } catch (InvalidMediaTypeException e) {
            throw new UnsupportedUploadTypeException();
        }
    }

    /** Body of {@code POST /api/v1/uploads/initialize}. */
    record InitializeRequest(String originalFilename, Long declaredSizeBytes) {}

    /** 201 response of initialize. */
    record InitializeResponse(UUID datasetId) {}

    /** 200 response of a recorded upload. */
    record UploadResponse(UUID datasetId, String safeFilename, long sizeBytes, String sha256Checksum) {}
}
