package de.tum.cit.aet.hephaestus.ai.budgets.probe;

import de.tum.cit.aet.hephaestus.ai.models.LlmAuthMode;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** The headers a provider call carries: the content type and the credential as its connection sends it. */
final class UpstreamHeaders {
    private UpstreamHeaders() {}

    static HttpHeaders of(LlmModelResolver.ProviderCredential credential) {
        HttpHeaders outgoing = new HttpHeaders();
        outgoing.setContentType(MediaType.APPLICATION_JSON);
        outgoing.set(HttpHeaders.ACCEPT_ENCODING, "identity");

        if (credential.apiKey() != null && !credential.apiKey().isBlank()) {
            if (credential.authMode() == LlmAuthMode.API_KEY) {
                outgoing.set("api-key", credential.apiKey());
            } else {
                outgoing.setBearerAuth(credential.apiKey());
            }
        }
        return outgoing;
    }
}
