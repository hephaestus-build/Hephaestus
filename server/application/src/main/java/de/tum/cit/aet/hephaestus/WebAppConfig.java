package de.tum.cit.aet.hephaestus;

/**
 * The config record that {@code index.html} carries as {@code <script type="application/json"
 * id="hephaestus-config">}. The web app reads it before it renders, so it needs no request to learn where it runs.
 *
 * @param version               The release version without a leading {@code v}.
 * @param clientUrl             The public origin of the web app.
 * @param serverUrl             The base URL of the API.
 * @param xsrfCookieName        The name of the CSRF double-submit cookie.
 * @param deploymentEnvironment The name of this deployment, such as {@code production}.
 * @param commit                The source commit of the release, or empty.
 * @param startedAt             When this server started, as an ISO instant. A rollout starts a new server.
 * @param browserFaultReports   Whether the web app reports the faults that readers meet.
 * @param pageExperienceMetrics Whether the web app reports page experience metrics.
 * @param pageTools             Whether the web app offers browser assistant page tools.
 * @param publicUsage           Whether Hephaestus in numbers is on (ADR 0153), so the footer links to it without a
 *                              read of the page's figures.
 */
record WebAppConfig(
        String version,
        String clientUrl,
        String serverUrl,
        String xsrfCookieName,
        String deploymentEnvironment,
        String commit,
        String startedAt,
        boolean browserFaultReports,
        boolean pageExperienceMetrics,
        boolean pageTools,
        boolean publicUsage) {

    /** The same record, with Hephaestus in numbers on. */
    WebAppConfig withPublicUsage() {
        return new WebAppConfig(
                version,
                clientUrl,
                serverUrl,
                xsrfCookieName,
                deploymentEnvironment,
                commit,
                startedAt,
                browserFaultReports,
                pageExperienceMetrics,
                pageTools,
                true);
    }
}
