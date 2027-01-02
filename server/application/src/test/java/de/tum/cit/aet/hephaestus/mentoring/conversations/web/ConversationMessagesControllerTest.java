package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationSubjectDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationTurnPartialDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationScopeEpoch;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class ConversationMessagesControllerTest {
    private final JsonMapper json = new JsonMapper();
    private final PersonalSessionOperations operations = mock(PersonalSessionOperations.class);
    private final AdmittedWorkService work = mock(AdmittedWorkService.class);
    private final ConversationAgentProperties properties = mock(ConversationAgentProperties.class);
    private final WorkspaceContext workspace = mock(WorkspaceContext.class);
    private final ConversationSubjects subjects = new ConversationSubjects(work);
    private final AssessmentPort assessments = mock(AssessmentPort.class);
    private final ConversationLinks links = new ConversationLinks(assessments, work);
    private final ConversationTimeline timeline = new ConversationTimeline(operations, json, subjects, links);
    private final ConversationMessagesController controller = new ConversationMessagesController(
            operations,
            timeline,
            mock(ConversationStreams.class),
            new ConversationQuestions(operations, timeline, subjects, properties, Clock.systemUTC()));

    @BeforeEach
    void signIn() {
        when(workspace.id()).thenReturn(7L);
        when(properties.maxPromptChars()).thenReturn(1_000);
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject("5")
                        .jti(UUID.randomUUID().toString())
                        .build()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private ObjectNode asks() {
        var input = json.createObjectNode();
        input.putObject("message").put("text", "Is this safe?");
        when(operations.input("app")).thenReturn(json.createObjectNode());
        when(operations.said(anyLong(), any(), any(), any(), any(), any())).thenReturn(input);
        return input;
    }

    private static ConversationTurnRequestDTO question(@Nullable ConversationSubjectDTO about) {
        return new ConversationTurnRequestDTO(UUID.randomUUID(), "Is this safe?", null, about);
    }

    @Test
    void shouldStoreNothingWhenThePersonCannotOpenTheWorkOfTheQuestion() {
        asks();
        when(work.shown(eq(7L), any(), anyCollection())).thenReturn(Map.of());
        var request = question(new ConversationSubjectDTO("42", "comment:9", null));
        assertThatThrownBy(() -> controller.submitConversationTurn(workspace, "main", request))
                .isInstanceOf(EntityNotFoundException.class);
        verify(operations, never()).submit(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    void shouldStoreTheAddressOfTheWorkAndShowItWithTheQuestion() {
        var input = asks();
        when(work.shown(eq(7L), any(), anyCollection())).thenReturn(Map.of(42L, ConversationSubjectsTest.item(42)));
        when(operations.inspect(eq(7L), any())).thenReturn(json.readTree("""
                {"turn":{"id":"19b87ac0-b202-4091-8123-a777fc5eb0ed","conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53",
                  "createdAt":"2026-01-02T00:00:01Z","requestId":"req","attempt":0,"maxAttempts":1,"scopeEpoch":13,
                  "position":29,"status":"QUEUED","surface":"APP"},
                 "question":{"scopeEpoch":13,"position":29,"room":"main","nativeId":"n","id":"26ca21eb-34b3-4668-9816-edc4de0b0dde",
                  "conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53","seq":11,"kind":"USER","surface":"APP","text":"Is this safe?",
                  "createdAt":"2026-01-01T00:00:00Z","deleted":false,
                  "links":[{"kind":"CHECK","id":"36ca21eb-34b3-4668-9816-edc4de0b0dde","text":"A sentence"}],
                  "about":{"item":"42","part":{"kind":"comment","id":"9"},"revision":"r1"}}}
                """));
        var response = controller.submitConversationTurn(
                workspace, "main", question(new ConversationSubjectDTO("42", "comment:9", "r1")));
        assertThat(input.required("message").required("about")).isEqualTo(json.readTree("""
                {"item":"42","part":{"kind":"comment","id":"9"},"revision":"r1"}
                """));
        var shown = Objects.requireNonNull(response.getBody()).question();
        // The reader cannot read this check, so the stored sentence stays on the server.
        assertThat(shown.links())
                .containsExactly(new ConversationLinkDTO(
                        ConversationLinkDTO.Kind.CHECK,
                        UUID.fromString("36ca21eb-34b3-4668-9816-edc4de0b0dde"),
                        false,
                        null,
                        null,
                        null,
                        null,
                        false));
        var about = Objects.requireNonNull(shown.about());
        assertThat(about.part()).isEqualTo("comment:9");
        assertThat(about.reference())
                .isEqualTo(ConversationSubjectsTest.item(42).reference());
    }

    @Test
    void keepsTheScopeHeaderPartialTurnAndSlackReceiptOfAnAdditionalRoom() {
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
            assertThat(turn.status()).isEqualTo(ConversationTurnDTO.Status.RUNNING);
            assertThat(Objects.requireNonNull(turn.partial()).activity())
                    .isEqualTo(ConversationTurnPartialDTO.Activity.TOOL);
        });
        var page = json.readTree("""
            {"scopeEpoch":13,"position":32,"nextCursor":"11","content":[
             {"scopeEpoch":13,"position":27,"room":"dm:T:D","nativeId":"1700000000.000001","id":"26ca21eb-34b3-4668-9816-edc4de0b0dde",
              "conversationId":"d5404395-f9e2-40fa-be68-2d318e14ce53","seq":11,"kind":"USER","surface":"TOOL","text":"Which revision?",
              "createdAt":"2026-01-01T00:00:00Z","deleted":false,"links":[],"delivery":"DELIVERED"}]}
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
                    assertThat(entry.about()).isNull();
                    assertThat(entry.surface()).isEqualTo(ConversationEntryDTO.Surface.TOOL);
                    assertThat(entry.slackDelivery()).isEqualTo(ConversationEntryDTO.SlackDelivery.DELIVERED);
                });
        assertThatThrownBy(() -> controller.listConversationEntries(workspace, room, "15.0", 5))
                .isInstanceOf(ResponseStatusException.class);
    }
}
