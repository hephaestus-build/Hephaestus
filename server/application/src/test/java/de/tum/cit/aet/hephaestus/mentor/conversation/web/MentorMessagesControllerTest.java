package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnPartialDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationScopeEpoch;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorMessagesControllerTest {
    @Test
    void keepsTheScopeHeaderPartialTurnAndSlackReceiptOfAnAdditionalRoom() {
        var json = new JsonMapper();
        var operations = mock(MentorOperations.class);
        var controller = new MentorMessagesController(
                operations,
                mock(ConversationAgentProperties.class),
                json,
                mock(ConversationRequestScope.class),
                mock(ConversationTimeline.class),
                mock(ConversationEntryService.class),
                mock(ConversationDeletions.class),
                mock(AssessmentPort.class));
        var workspace = mock(WorkspaceContext.class);
        when(workspace.id()).thenReturn(7L);
        String room = "d5404395-f9e2-40fa-be68-2d318e14ce53";
        var snapshot = json.readTree("""
            {"id":"d5404395-f9e2-40fa-be68-2d318e14ce53","scopeEpoch":13,"position":31,"threads":[],"latestSeq":15,
             "lastAnswerAt":"2026-01-02T00:00:00Z","lastReadAt":"2026-01-01T00:00:00Z",
             "activeTurns":[{"id":"19b87ac0-b202-4091-8123-a777fc5eb0ed","conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53",
              "createdAt":"2026-01-02T00:00:01Z","requestId":"req","attempt":1,"maxAttempts":1,"scopeEpoch":13,"position":29,"status":"RUNNING",
              "phase":"WORKING","surface":"APP","partial":{"activity":"TOOL","tool":"investigate","text":"","stage":"Reading the discussion"}}]}
            """);
        var query = json.createObjectNode()
                .put("op", "timeline")
                .put("section", "snapshot")
                .put("conversation", room);
        when(operations.inspect(7L, query)).thenReturn(snapshot);
        var response = controller.getConversation(workspace, room);
        assertThat(response.getHeaders().getFirst(ConversationScopeEpoch.HEADER))
                .isEqualTo("13");
        var current = Objects.requireNonNull(response.getBody());
        assertThat(current.position()).isEqualTo(31);
        assertThat(response.getHeaders().getFirst(ConversationScopeEpoch.POSITION_HEADER))
                .isEqualTo("31");
        assertThat(current.lastAnswerAt()).isAfter(current.lastReadAt());
        assertThat(current.activeTurns()).singleElement().satisfies(turn -> {
            assertThat(turn.position()).isEqualTo(29);
            assertThat(turn.status()).isEqualTo(ConversationTurn.Status.RUNNING);
            assertThat(Objects.requireNonNull(turn.partial()).activity())
                    .isEqualTo(ConversationTurnPartialDTO.Activity.TOOL);
        });
        var page = json.readTree("""
            {"scopeEpoch":13,"position":32,"nextCursor":"11","content":[
             {"scopeEpoch":13,"position":27,"room":"dm:T:D","nativeId":"1700000000.000001","id":"26ca21eb-34b3-4668-9816-edc4de0b0dde",
              "conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53","seq":11,"kind":"USER","surface":"SLACK","text":"Which revision?",
              "createdAt":"2026-01-01T00:00:00Z","deleted":false,"links":[],"slackDelivery":"DELIVERED"}]}
            """);
        when(operations.inspect(
                        7L,
                        query.deepCopy()
                                .put("section", "page")
                                .put("before", 15L)
                                .put("size", 5)))
                .thenReturn(page);
        var result = controller.listConversationEntries(workspace, room, "15", 5);
        assertThat(result.getHeaders().getFirst(ConversationScopeEpoch.HEADER)).isEqualTo("13");
        assertThat(result.getHeaders().getFirst(ConversationScopeEpoch.POSITION_HEADER))
                .isEqualTo("32");
        assertThat(Objects.requireNonNull(result.getBody()).content())
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.position()).isEqualTo(27);
                    assertThat(entry.slackDelivery()).isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
                });
        assertThatThrownBy(() -> controller.listConversationEntries(workspace, room, "15.0", 5))
                .isInstanceOf(ResponseStatusException.class);
    }
}
