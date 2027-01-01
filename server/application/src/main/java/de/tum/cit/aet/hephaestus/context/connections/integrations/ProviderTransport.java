package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import java.net.URI;
import java.util.Optional;
import java.util.Set;

/** Only the provider's HTTP implementation in Connections receives the credential. */
public interface ProviderTransport {
    String provider();

    Transport bind(
            Receiver receiver,
            long server,
            URI origin,
            String team,
            ConnectionVersion version,
            Set<Operation> allowed,
            Optional<CredentialBundle> credential);
}
