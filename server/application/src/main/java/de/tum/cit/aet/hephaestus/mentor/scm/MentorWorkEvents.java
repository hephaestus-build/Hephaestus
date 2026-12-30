package de.tum.cit.aet.hephaestus.mentor.scm;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import tools.jackson.databind.node.JsonNodeFactory;

/** Sends the occasion only. A subscribed Mentor still has to read the work as its owner. */
@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
public class MentorWorkEvents {
    private final ItemEventService events;
    private final RuntimeClient client;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void recorded(ItemEventRecorded recorded) {
        long workspace = recorded.workspaceId();
        var event = events.find(workspace, recorded.eventId()).orElse(null);
        if (event == null || event.stop() != null || event.itemId() != recorded.itemId() || event.itemVersion() == null)
            return;
        String signal;
        if (event.name().equals(ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED)) signal = "checks";
        else if (event.name().equals(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED)
                || event.name().equals(ScmItemEvents.ISSUE_UPDATED)) signal = "revision";
        else if (event.name().equals(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED)) signal = "reply";
        else return;
        String work = Long.toString(event.itemId());
        String key = recorded.eventId().toString();
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("work", work)
                .put("revision", event.itemVersion())
                .put("event", signal)
                .put("at", event.occurredAt().toString());
        var reply = client.post("event", workspace, "mentor:work:" + work, "system", 1, "OPERATIONAL", key, body);
        if (!reply.required("ok").asBoolean())
            throw new IllegalStateException("The runtime has not acknowledged the change.");
    }
}
