package de.tum.cit.aet.hephaestus.connections.integrations.outline.credential;

import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineApiClient;
import java.util.Optional;

public interface OutlineApiKeyClient {
    OutlineApiClient.OutlineIdentity validateToken(String serverUrl, String token);

    Optional<OutlineApiClient.OutlineTokenDescription> describeToken(String serverUrl, String token);
}
