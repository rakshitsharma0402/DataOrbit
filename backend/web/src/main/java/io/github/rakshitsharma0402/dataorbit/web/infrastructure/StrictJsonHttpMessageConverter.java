package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import org.springframework.core.ResolvableType;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the request bodies of the {@code /api/v2} controllers and rejects unknown fields with
 * {@code 400} (specification 05, section 2.3: fail fast rather than silently ignore a typo). It only
 * reads types of the {@code web} module, so {@code /api/v1} keeps its behaviour.
 */
public final class StrictJsonHttpMessageConverter extends JacksonJsonHttpMessageConverter {

    private static final String WEB_PACKAGE = "io.github.rakshitsharma0402.dataorbit.web.";

    public StrictJsonHttpMessageConverter() {
        super(JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build());
    }

    @Override
    public boolean canRead(ResolvableType type, MediaType mediaType) {
        Class<?> clazz = type.resolve();
        return clazz != null && clazz.getName().startsWith(WEB_PACKAGE) && super.canRead(type, mediaType);
    }

    @Override
    public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
        return false;
    }
}
