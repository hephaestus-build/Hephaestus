package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import org.springframework.http.HttpHeaders;

/** The address of GitHub's REST API, and the version of it that every request asks for. */
public interface GitHubRestApi {
    String BASE_URL = "https://api.github.com";

    /** The form of an answer that GitHub's documentation recommends for every request. */
    String JSON = "application/vnd.github+json";

    /** Sets the version on the default headers of a client or on one request. */
    static void setVersion(HttpHeaders headers) {
        headers.set("X-GitHub-Api-Version", "2022-11-28");
    }
}
