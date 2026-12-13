package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import java.util.UUID;

/** An expected failure of an ingestion command or query, with a safe detail. */
public class IngestionException extends DataOrbitException {

    private static final long serialVersionUID = 1L;

    /** The resource type of an ingestion request in errors and events. */
    public static final String INGESTION_REQUEST = "INGESTION_REQUEST";

    public IngestionException(ErrorCode errorCode, String safeDetail, UUID requestId) {
        super(errorCode, safeDetail, requestId == null ? null : new ResourceRef(INGESTION_REQUEST, requestId));
    }
}
