package de.tum.cit.aet.hephaestus.mentor.scm;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventView;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class MentorWorkEventsTest {
    @Test
    void ignoresASubmittedReviewWithoutAnActualReply() {
        var events = mock(ItemEventService.class);
        var client = mock(RuntimeClient.class);
        var id = UUID.randomUUID();
        when(events.find(17, id))
                .thenReturn(Optional.of(new ItemEventView(
                        42, ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED, "abc", null, Instant.EPOCH)));
        new MentorWorkEvents(events, client).recorded(new ItemEventRecorded(17, id, 42));
        verifyNoInteractions(client);
    }

    @Test
    void routesOnlyTheRecordedWorkspaceItemAndVersion() {
        var events = mock(ItemEventService.class);
        var client = mock(RuntimeClient.class);
        var listener = new MentorWorkEvents(events, client);
        var id = UUID.randomUUID();
        var at = Instant.parse("2026-01-01T10:00:00Z");
        var occasion = new ItemEventRecorded(17, id, 42);
        when(events.find(17, id))
                .thenReturn(Optional.of(
                        new ItemEventView(43, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED, "abc", null, at)))
                .thenReturn(Optional.of(new ItemEventView(
                        42, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED, "abc", ItemEventView.Stop.REMOVED, at)))
                .thenReturn(Optional.of(
                        new ItemEventView(42, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED, "abc", null, at)));
        listener.recorded(occasion);
        listener.recorded(occasion);
        verifyNoInteractions(client);
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("work", "42")
                .put("revision", "abc")
                .put("event", "checks")
                .put("at", at.toString());
        when(client.post("event", 17, "mentor:work:42", "system", 1, "OPERATIONAL", id.toString(), body))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("ok", true));
        listener.recorded(occasion);
        verify(client).post("event", 17, "mentor:work:42", "system", 1, "OPERATIONAL", id.toString(), body);
    }
}
