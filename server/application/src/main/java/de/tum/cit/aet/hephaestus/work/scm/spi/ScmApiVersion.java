package de.tum.cit.aet.hephaestus.work.scm.spi;

import org.springframework.http.HttpHeaders;

/** Applies the provider API version to both client defaults and individual requests. */
public final class ScmApiVersion {
    private ScmApiVersion() {}

    public static void applyToGitHub(HttpHeaders headers) {
        headers.set("X-GitHub-Api-Version", "2022-11-28");
    }
}
