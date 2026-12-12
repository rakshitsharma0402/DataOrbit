package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The contract of one {@code /api/v2} endpoint beyond its success shape (specification 05,
 * section 7): the permission it needs and the error codes it can answer. {@link OpenApiDocs} adds
 * both to the generated OpenAPI document, so the committed document lists every endpoint's errors.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ApiContract {

    /**
     * The permission code checked ({@code Permission}), {@code platform.admin} for endpoints of
     * platform administrators, or empty when only a session (or nothing) is needed.
     */
    String permission() default "";

    /**
     * The endpoint's own error codes, by name (for example {@code "WORKSPACE_NOT_FOUND"}). The codes
     * every endpoint of its kind can answer (no session, CSRF, origin, idempotency) are added by
     * {@link OpenApiDocs}.
     */
    String[] errors() default {};

    /** The success status: 200, 201 (created, with Location) or 204 (no body). */
    int success() default 200;

    /** Whether the endpoint needs a session; public endpoints set false. */
    boolean authenticated() default true;
}
