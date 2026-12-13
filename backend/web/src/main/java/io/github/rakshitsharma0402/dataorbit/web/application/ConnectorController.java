package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorRegistry;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ListBody;
import io.github.rakshitsharma0402.dataorbit.web.application.IngestionDtos.Connector;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Capability discovery of the built-in connectors (book 4.13). */
@RestController
@RequestMapping("/api/v2/connectors")
public class ConnectorController {

    private final ConnectorRegistry registry;

    public ConnectorController(ConnectorRegistry registry) {
        this.registry = registry;
    }

    /** Every connector with its direction and capabilities. Needs a session. */
    @ApiContract
    @GetMapping
    public ListBody<Connector> list() {
        return new ListBody<>(registry.list().stream().map(Connector::of).toList());
    }
}
