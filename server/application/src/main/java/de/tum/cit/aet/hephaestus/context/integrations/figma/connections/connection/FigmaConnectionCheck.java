package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer.Unanswered;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Opening a client asks Figma whose token this is, and that is the whole check. Figma names the scopes of a token
 * nowhere, so the answer leaves them open.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaConnectionCheck implements ConnectionCheck {
    private final ConnectionClients clients;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public Answer check(long workspaceId, long connectionId) {
        try {
            clients.open(new Receiver(workspaceId, connectionId));
            return new Answer.Known(ConnectionCheckDTO.undescribed());
        } catch (ProviderReply.ThrottleException limited) {
            return new Answer.Unknown(new Unanswered(
                    "Figma limits requests and did not answer", new ProviderReply.Throttled(limited.until())));
        } catch (FigmaApi.Failure failure) {
            return failure.reason() == Reason.REFUSED ? new Answer.Known(ConnectionCheckDTO.refused()) : unknown();
        } catch (SecurityException changed) {
            // The token could not be renewed, or the connection changed during the check. Neither is a refusal by
            // Figma.
            return unknown();
        }
    }

    private static Answer unknown() {
        return new Answer.Unknown(new Unanswered("Figma did not answer about this connection"));
    }
}
