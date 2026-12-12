package io.github.rakshitsharma0402.dataorbit.app;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.web.infrastructure.OpenApiDocs;
import io.swagger.v3.oas.models.OpenAPI;

/**
 * The OpenAPI document of {@code /api/v2}, generated from the controllers and served at
 * {@code /api/v2/openapi.json} (specification 05, section 7; settings under {@code springdoc} in
 * {@code application.yml}). The committed copy is {@code docs/api/openapi-v2.json}.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    @Bean
    OpenAPI dataOrbitOpenApi() {
        return OpenApiDocs.base();
    }

    @Bean
    OperationCustomizer apiContractCustomizer() {
        return OpenApiDocs.operations();
    }

    @Bean
    OpenApiCustomizer stableDocumentCustomizer() {
        return OpenApiDocs.document();
    }
}
