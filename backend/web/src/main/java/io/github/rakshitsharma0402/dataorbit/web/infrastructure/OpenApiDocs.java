package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.web.method.HandlerMethod;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentityErrors;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobErrors;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionErrors;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryErrors;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.media.UUIDSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.servers.Server;

/**
 * Shapes the generated OpenAPI document (specification 05, section 7) so that it is complete and
 * byte-for-byte reproducible: fixed info and server, the problem+json error schema, each
 * endpoint's {@link ApiContract} (permission as {@code x-permission}, errors grouped by status with
 * their codes), the CSRF and Idempotency-Key headers, and paths and schemas in sorted order.
 */
public final class OpenApiDocs {

    /** The error codes that {@link ApiContract#errors()} may name. */
    static final Map<String, ErrorCode> CODES = codes(KernelErrors.class, IdentityErrors.class,
            CatalogErrors.class, JobErrors.class, IngestionErrors.class, QualityErrors.class, PipelineErrors.class,
            DeliveryErrors.class,             IdempotencyFilter.class);

    private static final String PROBLEM = "Problem";
    private static final String PROBLEM_REF = "#/components/schemas/" + PROBLEM;

    private OpenApiDocs() {
    }

    /** The fixed document-level parts. */
    public static OpenAPI base() {
        return new OpenAPI()
                .info(new Info().title("DataOrbit API").version("v2")
                        .description("""
                                The DataOrbit v2 REST API. Sign in with POST /api/v2/session; the session cookie \
                                authenticates later requests, and unsafe methods also send the session's CSRF \
                                token in X-CSRF-Token. Errors are application/problem+json with a stable code. \
                                Live updates are on the WebSocket at /api/v2/ws."""))
                .servers(List.of(new Server().url("/")));
    }

    /** Adds the contract of each endpoint. */
    public static OperationCustomizer operations() {
        return (Operation operation, HandlerMethod handler) -> {
            ApiContract contract = handler.getMethodAnnotation(ApiContract.class);
            if (contract == null) {
                throw new IllegalStateException("/api/v2 endpoint without @ApiContract: " + handler.getShortLogMessage());
            }
            if (!contract.permission().isEmpty()) {
                operation.addExtension("x-permission", contract.permission());
            }
            boolean post = handler.getMethod().isAnnotationPresent(org.springframework.web.bind.annotation.PostMapping.class);
            boolean unsafe = post
                    || handler.getMethod().isAnnotationPresent(org.springframework.web.bind.annotation.DeleteMapping.class)
                    || handler.getMethod().isAnnotationPresent(org.springframework.web.bind.annotation.PutMapping.class)
                    || handler.getMethod().isAnnotationPresent(org.springframework.web.bind.annotation.PatchMapping.class);
            if (contract.authenticated() && unsafe) {
                operation.addParametersItem(new HeaderParameter().name(ApiSecurityFilter.CSRF_HEADER).required(true)
                        .description("The CSRF token of the session (GET /api/v2/session).").schema(new StringSchema()));
            }
            org.springframework.web.bind.annotation.PostMapping postMapping =
                    handler.getMethodAnnotation(org.springframework.web.bind.annotation.PostMapping.class);
            boolean byteUpload = postMapping != null && java.util.Arrays.asList(postMapping.consumes())
                    .contains(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM_VALUE);
            if (contract.authenticated() && post && !byteUpload) {
                operation.addParametersItem(new HeaderParameter().name(IdempotencyFilter.HEADER).required(false)
                        .description("Repeats of the same request with the same key within 24 hours get the first response.")
                        .schema(new UUIDSchema()));
            }
            operation.setOperationId(operationId(handler));
            ApiResponses responses = operation.getResponses() == null ? new ApiResponses() : operation.getResponses();
            ApiResponse ok = responses.remove("200");
            if (contract.success() == 204 || ok == null) {
                responses.addApiResponse(String.valueOf(contract.success()), new ApiResponse().description("No Content"));
            } else {
                responses.addApiResponse(String.valueOf(contract.success()),
                        ok.description(contract.success() == 201 ? "Created; Location names the new resource" : "OK"));
            }
            Map<Integer, List<String>> byStatus = new TreeMap<>();
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            if (contract.authenticated()) {
                names.add("UNAUTHENTICATED");
                names.add("SESSION_EXPIRED");
            }
            if (unsafe) {
                names.add("FORBIDDEN"); // another browser origin
            }
            if (contract.authenticated() && unsafe) {
                names.add("CSRF_TOKEN_INVALID");
            }
            if (contract.authenticated() && post && !byteUpload) {
                names.add("INVALID_REQUEST"); // a malformed Idempotency-Key
                names.add(IdempotencyFilter.IDEMPOTENCY_KEY_REUSED.code());
            }
            names.addAll(List.of(contract.errors()));
            for (String name : names) {
                ErrorCode code = CODES.get(name);
                if (code == null) {
                    throw new IllegalStateException("Unknown error code " + name + " on " + handler.getShortLogMessage());
                }
                byStatus.computeIfAbsent(Problems.status(code.category()).value(), status -> new ArrayList<>()).add(name);
            }
            byStatus.forEach((status, codes) -> {
                ApiResponse error = new ApiResponse()
                        .description(String.join(", ", codes))
                        .content(new Content().addMediaType(Problems.PROBLEM_JSON.toString(),
                                new MediaType().schema(new Schema<>().$ref(PROBLEM_REF))));
                error.addExtension("x-error-codes", List.copyOf(codes));
                responses.addApiResponse(String.valueOf(status), error);
            });
            operation.setResponses(responses);
            return operation;
        };
    }

    /** {@code accountsCreate}-style IDs: the controller's resource and the method, unique and stable. */
    private static String operationId(HandlerMethod handler) {
        String controller = handler.getBeanType().getSimpleName().replace("Controller", "");
        String method = handler.getMethod().getName();
        return Character.toLowerCase(controller.charAt(0)) + controller.substring(1)
                + Character.toUpperCase(method.charAt(0)) + method.substring(1);
    }

    /** Adds the shared schemas and sorts paths and schemas so the document is stable. */
    public static OpenApiCustomizer document() {
        return openApi -> {
            Components components = openApi.getComponents() == null ? new Components() : openApi.getComponents();
            components.addSchemas(PROBLEM, problemSchema());
            if (components.getSchemas() != null) {
                components.setSchemas(new TreeMap<>(components.getSchemas()));
            }
            openApi.setComponents(components);
            if (openApi.getPaths() != null) {
                Paths sorted = new Paths();
                new TreeMap<>(openApi.getPaths()).forEach(sorted::addPathItem);
                openApi.setPaths(sorted);
            }
        };
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Schema<?> problemSchema() {
        Map<String, Schema> properties = new LinkedHashMap<>();
        properties.put("type", new StringSchema());
        properties.put("title", new StringSchema());
        properties.put("status", new IntegerSchema());
        properties.put("detail", new StringSchema());
        properties.put("code", new StringSchema().description("Stable error code"));
        properties.put("correlationId", new UUIDSchema());
        properties.put("resource", new ObjectSchema().addProperty("type", new StringSchema())
                .addProperty("id", new StringSchema()));
        properties.put("fieldErrors", new io.swagger.v3.oas.models.media.ArraySchema().items(new ObjectSchema()
                .addProperty("field", new StringSchema()).addProperty("code", new StringSchema())
                .addProperty("message", new StringSchema())));
        return new ObjectSchema().description("RFC 9457 problem details (specification 05, section 4)")
                .properties(properties).required(List.of("type", "title", "status", "code"));
    }

    private static Map<String, ErrorCode> codes(Class<?>... holders) {
        Map<String, ErrorCode> codes = new LinkedHashMap<>();
        for (Class<?> holder : holders) {
            for (Field field : holder.getFields()) {
                if (Modifier.isStatic(field.getModifiers()) && field.getType() == ErrorCode.class) {
                    try {
                        ErrorCode code = (ErrorCode) field.get(null);
                        codes.put(code.code(), code);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }
        return Map.copyOf(codes);
    }
}
