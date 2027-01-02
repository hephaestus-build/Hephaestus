package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import java.net.URI;
import java.util.Optional;

/** Only the provider's HTTP implementation in Connections receives the credential. */
public interface ProviderTransport {
    String provider();

    /** @param purpose why the client is opened. It decides whether a paused connection still gives its credential */
    Transport bind(
            Receiver receiver,
            long server,
            URI origin,
            String team,
            ConnectionVersion version,
            Optional<CredentialBundle> credential,
            ConnectionPurpose purpose);
}
