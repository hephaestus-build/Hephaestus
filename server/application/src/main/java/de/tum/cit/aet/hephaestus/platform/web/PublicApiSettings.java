package de.tum.cit.aet.hephaestus.platform.web;

import java.net.URI;

/** Public addresses and the cookie names that browsers use to call this deployment. */
public interface PublicApiSettings {
    URI issuer();

    String apiBaseUrl();

    /** The cookie that carries a browser session's access token. */
    String cookieName();

    String csrfCookieName();
}
