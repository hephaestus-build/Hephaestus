package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;

/**
 * The claim commits its publication with the account changes. Until the listener finishes, that publication
 * closes the gap between the database commit and the fences on the two Mentor objects.
 */
@Component
@Order(30)
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorAbsorption implements AccountAbsorptionContributor {
    private final ObjectProvider<RuntimeClient> clients;
    private final WorkspaceMemberships memberships;
    private final ApplicationEventPublisher events;
    private final EventPublicationStore publications;

    public record Transfer(long workspace, long source, long target) {}

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        // Runtime configuration can change across restarts. Its absence cannot prove an empty history.
        // The membership contributor removes the old rows in finish. Include former memberships for erasure.
        for (long workspace : memberships.workspaceIds(unclaimedAccountId)) {
            events.publishEvent(new Transfer(workspace, unclaimedAccountId, claimedAccountId));
        }
    }

    boolean pending(long workspace, long account) {
        return publications.hasOpenTransfer(Transfer.class, workspace, account);
    }

    public void check(long workspace, long account) {
        if (pending(workspace, account)) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void transfer(Transfer transfer) {
        var client = clients.getIfAvailable();
        if (client == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        String source = Long.toString(transfer.source());
        var body = MentorOperations.owner(transfer.target(), "owner")
                .put("op", "absorb")
                .put("generation", 1)
                .put("source", source);
        int previous = -1;
        while (previous < Integer.MAX_VALUE) {
            var reply = client.post(
                    "control",
                    transfer.workspace(),
                    "mentor:" + transfer.target(),
                    "system",
                    1,
                    "PERSONAL",
                    "absorb/" + source,
                    body);
            var ok = reply.path("ok");
            var value = reply.path("value");
            var state = value.path("state").asString("");
            if (!ok.isBoolean() || !ok.booleanValue()) break;
            if (state.equals("finished")) return;
            var progress = value.path("progress");
            if (!state.equals("running")
                    || !progress.isIntegralNumber()
                    || !progress.canConvertToInt()
                    || progress.intValue() <= previous) break;
            previous = progress.intValue();
        }
        throw new IllegalStateException("The runtime has not confirmed the conversation transfer.");
    }
}
