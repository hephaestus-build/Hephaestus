package de.tum.cit.aet.hephaestus.connections.scm.github;

import org.springframework.http.HttpHeaders;
import org.springframework.modulith.NamedInterface;

/** The address of GitHub's REST API, and the version of it that every request asks for. */
@NamedInterface(name = "api", propagate = false)
public interface GitHubRestApi {
    String BASE_URL = "https://api.github.com";

    /** Sets the version on the default headers of a client or on one request. */
    static void setVersion(HttpHeaders headers) {
        headers.set("X-GitHub-Api-Version", "2022-11-28");
    }
}
