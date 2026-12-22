package de.tum.cit.aet.hephaestus.connections.outline.client;

import java.util.Optional;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "api", propagate = false)
public interface OutlineTokenClient {
    OutlineApiClient.OutlineIdentity validateToken(String serverUrl, String token);

    Optional<OutlineApiClient.OutlineTokenDescription> describeToken(String serverUrl, String token);
}
