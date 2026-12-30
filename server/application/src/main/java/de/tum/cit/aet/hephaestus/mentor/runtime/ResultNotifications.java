package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AcceptedResultAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class ResultNotifications {
    private final MentorAbsorption absorption;
    private final AcceptedResultAccess access;
    private final RuntimeClient client;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void accepted(ResultAccepted event) {
        var receipt = access.current(event).orElse(null);
        if (receipt == null) return;
        absorption.check(event.workspaceId(), event.accountId());
        String key = event.resultId() + "/" + event.accountId();
        var body = JsonNodeFactory.instance.objectNode();
        body.putObject("to").put("kind", "mentor").put("person", Long.toString(event.accountId()));
        body.putObject("cause")
                .put("source", "review")
                .put("id", key)
                .put("at", receipt.recordedAt().toString());
        body.putObject("event")
                .put("kind", "result")
                .put("review", event.reviewId().toString())
                .put("result", event.resultId().toString());
        var reply = client.result(event.workspaceId(), event.accountId(), receipt.audience(), key, body);
        var position = reply.path("value").path("position");
        if (!reply.path("ok").isBoolean()
                || !reply.path("ok").booleanValue()
                || !position.isIntegralNumber()
                || !position.canConvertToLong()
                || position.longValue() < 1)
            throw new IllegalStateException("The runtime has not acknowledged the result.");
    }
}
