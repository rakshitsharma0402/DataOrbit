package io.github.rakshitsharma0402.dataorbit.web.application;

import org.springframework.boot.info.BuildProperties;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;

/** {@code GET /api/v2/version}: which DataOrbit backend runs (as V1's {@code /api/v1/version}). */
@RestController
@RequestMapping(path = "/api/v2", produces = MediaType.APPLICATION_JSON_VALUE)
public class VersionV2Controller {

    private final Version version;

    public VersionV2Controller(BuildProperties buildProperties) {
        this.version = new Version("DataOrbit", buildProperties.getVersion());
    }

    /** The product name and version. Public. */
    @GetMapping("/version")
    @ApiContract(authenticated = false)
    public Version version() {
        return version;
    }

    /** Response body of {@code GET /api/v2/version}. */
    public record Version(String name, String version) {
    }
}
