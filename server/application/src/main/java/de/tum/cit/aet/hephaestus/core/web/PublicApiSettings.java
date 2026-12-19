package de.tum.cit.aet.hephaestus.core.web;

import java.net.URI;

/** Public addresses and the cookie name that browsers use to call this deployment. */
public interface PublicApiSettings {
    URI issuer();

    String apiBaseUrl();

    String csrfCookieName();
}
