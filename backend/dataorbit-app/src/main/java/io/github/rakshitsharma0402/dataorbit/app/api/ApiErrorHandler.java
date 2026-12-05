package io.github.rakshitsharma0402.dataorbit.app.api;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import io.github.rakshitsharma0402.dataorbit.ingestion.UploadIncompleteException;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadRecoveryRequiredException;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadTooLargeException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotDownloadableException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;

/**
 * Translates outcomes into the stable error envelope (handbook chapter 15, decision BF). Messages
 * are fixed text. Server failures are logged with their cause for diagnosis; the response carries
 * only the code and message.
 */
@RestControllerAdvice(basePackageClasses = UploadController.class)
class ApiErrorHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiErrorHandler.class);

    @ExceptionHandler({InvalidRequestException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ApiError> invalidRequest(Exception e) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "The request is malformed or has invalid fields.", null);
    }

    @ExceptionHandler(DatasetNotFoundException.class)
    ResponseEntity<ApiError> notFound(DatasetNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, "DATASET_NOT_FOUND", "The dataset does not exist.", e.datasetId());
    }

    @ExceptionHandler(UploadConflictException.class)
    ResponseEntity<ApiError> conflict(UploadConflictException e) {
        return error(HttpStatus.CONFLICT, "UPLOAD_CONFLICT",
                "The dataset is not ready for this upload. Check its status before trying again.", e.datasetId());
    }

    @ExceptionHandler(DatasetNotDownloadableException.class)
    ResponseEntity<ApiError> notDownloadable(DatasetNotDownloadableException e) {
        return error(HttpStatus.CONFLICT, "DATASET_NOT_DOWNLOADABLE",
                "Only a stored valid dataset can be downloaded.", e.datasetId());
    }

    @ExceptionHandler(JobConflictException.class)
    ResponseEntity<ApiError> processingConflict(JobConflictException e) {
        return error(HttpStatus.CONFLICT, "PROCESSING_CONFLICT",
                "The dataset cannot be processed now. Check its status before trying again.", e.datasetId());
    }

    @ExceptionHandler(UploadTooLargeException.class)
    ResponseEntity<ApiError> tooLarge(UploadTooLargeException e) {
        return error(HttpStatus.CONTENT_TOO_LARGE, "UPLOAD_TOO_LARGE",
                "The upload is larger than the maximum of " + e.maxBytes() + " bytes.", e.datasetId());
    }

    @ExceptionHandler({UnsupportedUploadTypeException.class, HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ApiError> unsupportedType(Exception e) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "Send upload content as text/csv and other requests as application/json.", null);
    }

    @ExceptionHandler(UploadIncompleteException.class)
    ResponseEntity<ApiError> incomplete(UploadIncompleteException e) {
        LOG.warn("Upload of dataset {} did not complete; the claim was released", e.datasetId(), e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_INCOMPLETE",
                "The upload did not complete and nothing was stored. Upload the file again.", e.datasetId());
    }

    @ExceptionHandler(UploadRecoveryRequiredException.class)
    ResponseEntity<ApiError> recoveryRequired(UploadRecoveryRequiredException e) {
        LOG.error("Upload of dataset {} was not recorded; its evidence was kept for recovery", e.datasetId(), e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_RECOVERY_REQUIRED",
                "The upload could not be recorded. Its data was kept for recovery; check the dataset status.",
                e.datasetId());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception e) {
        LOG.error("Unexpected API failure", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred.", null);
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String code, String message, UUID datasetId) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApiError(code, message, datasetId));
    }
}
