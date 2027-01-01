package de.tum.cit.aet.hephaestus.ai.providers.probe;

import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmAuthMode;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** The headers a provider call carries: the content type and the credential in the shape the provider's protocol expects. */
final class UpstreamHeaders {
    private UpstreamHeaders() {}

    static HttpHeaders of(LlmModelResolver.ProxyCredential credential) {
        HttpHeaders outgoing = new HttpHeaders();
        outgoing.setContentType(MediaType.APPLICATION_JSON);
        outgoing.set(HttpHeaders.ACCEPT_ENCODING, "identity");

        if (LlmApiProtocol.ANTHROPIC_MESSAGES.wire().equals(credential.apiProtocol())) {
            outgoing.set("anthropic-version", "2023-06-01");
            if (credential.apiKey() != null && !credential.apiKey().isBlank())
                outgoing.set("x-api-key", credential.apiKey());
            return outgoing;
        }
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
