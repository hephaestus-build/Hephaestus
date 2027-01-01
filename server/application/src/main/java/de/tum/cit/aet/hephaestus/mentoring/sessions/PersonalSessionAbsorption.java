package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;

/**
 * The claim commits its publication with the account changes. Until the listener finishes, that publication
 * closes the gap between the database commit and the fences on the two personal sessions.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalSessionAbsorption {
    private final PersonalSessionRuntime runtime;
    private final EventPublicationStore publications;

    public record Transfer(long workspace, long source, long target) {}

    public void check(long workspace, long account) {
        if (publications.hasOpenTransfer(Transfer.class, workspace, account))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void transfer(Transfer transfer) {
        var client = runtime.requireClient();
        String source = Long.toString(transfer.source());
        var body = PersonalSessionOperations.body(transfer.workspace(), transfer.target())
                .put("op", "absorb")
                .put("generation", 1)
                .put("source", source);
        int previous = -1;
        while (previous < Integer.MAX_VALUE) {
            var reply = client.post(
                    "control",
                    transfer.workspace(),
                    PersonalSessionOperations.owner(transfer.workspace(), transfer.target()),
                    "system",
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
