package io.github.rakshitsharma0402.dataorbit.app.api;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The one error body every API failure returns (handbook chapter 15, decision BF): a stable machine
 * code, a fixed safe message, and the dataset when it is known. Never a stack trace, storage key or
 * local path.
 *
 * @param code the stable code the frontend branches on
 * @param message a fixed, human-readable explanation
 * @param datasetId the dataset concerned, omitted when unknown
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ApiError(String code, String message, UUID datasetId) {}
