package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import java.util.Optional;

public interface OutlineApiKeyClient {
    OutlineApiClient.OutlineIdentity validateToken(String serverUrl, String token);

    Optional<OutlineApiClient.OutlineTokenDescription> describeToken(String serverUrl, String token);
}
