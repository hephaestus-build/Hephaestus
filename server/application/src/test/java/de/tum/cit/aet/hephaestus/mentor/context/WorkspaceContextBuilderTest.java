package de.tum.cit.aet.hephaestus.mentor.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.PracticeCatalogContentSource;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.WorkspaceContentSource;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WorkspaceContextBuilderTest extends BaseUnitTest {

    private static String ch(int codePoint) {
        return new String(Character.toChars(codePoint));
    }

    private final ConversationContextRequest request = new ConversationContextRequest(
            1, 2, UUID.randomUUID(), null, Access.FULL, ConversationContextRequest.Sources.NONE);

    private WorkspaceContextBuilder builder(ContentSource... sources) {
        return new WorkspaceContextBuilder(List.of(sources));
    }

    private ContentSource source(String path, byte[] bytes) {
        return new ContentSource() {
            @Override
            public boolean supports(ConversationContextRequest request) {
                return true;
            }

            @Override
            public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
                files.put(path, bytes);
            }
        };
    }

    @ParameterizedTest
    @EnumSource(
            value = Access.class,
            names = {"WORKSPACE", "GRANTED"})
    void shouldDenyUnlistedSourcesWithOrWithoutAGrant(Access access) {
        var accounts = mock(AccountSummaryQuery.class);
        var work = mock(ConversationWorkQuery.class);
        var summaries = mock(Workspaces.class);
        when(summaries.find(1L))
                .thenReturn(Optional.of(new WorkspaceFacts(1L, "acme", "Acme", false, WorkspaceFacts.State.ACTIVE)));
        var json = new JsonMapper();
        var unknown = mock(ContentSource.class);
        var contexts = builder(
                unknown,
                new WorkspaceContentSource(accounts, summaries, work, json),
                new PracticeCatalogContentSource(mock(FeedbackPractices.class), json),
                source("inputs/context/new.json", new byte[0]));

        var built = contexts.build(new ConversationContextRequest(
                1L, 2L, UUID.randomUUID(), null, access, ConversationContextRequest.Sources.NONE));

        assertThat(built).containsOnlyKeys(WorkspaceContentSource.OUTPUT_KEY, PracticeCatalogContentSource.OUTPUT_KEY);
        assertThat(contexts.read(1, 2, "inputs/context/new/1.json", access, ConversationContextRequest.Sources.NONE))
                .isEmpty();
        verifyNoInteractions(accounts, work, unknown);
    }

    @Test
    void stagesAnIndependentCopyOfEachSourceFile() {
        byte[] bytes = {'{', '}'};
        var captured = builder(source("inputs/context/one.json", bytes)).build(request);
        bytes[0] = '[';
        assertThat(captured.get("inputs/context/one.json")).containsExactly((byte) '{', (byte) '}');
    }

    @Test
    void shouldMarkHiddenCharactersInConversationContext() {
        var captured = builder(source(
                        "inputs/context/thread.json",
                        ("{\"text\":\"hi" + ch(0x2066) + "there\"}").getBytes(StandardCharsets.UTF_8)))
                .build(request);

        assertThat(new String(captured.get("inputs/context/thread.json"), StandardCharsets.UTF_8))
                .isEqualTo("{\"text\":\"hi⟦U+2066⟧there\"}");
    }

    @Test
    void shouldMarkHiddenCharactersInAResourceThatHephaestusReads() {
        var reader = mock(ContentSource.class);
        var path = "inputs/context/merge_readiness/17.json";
        var detail = JsonMapper.builder().build().createObjectNode().put("title", "ok" + ch(0x202E) + "done");
        when(reader.read(1, 2, path, ConversationContextRequest.Sources.NONE)).thenReturn(Optional.of(detail));

        assertThat(builder(reader).read(1, 2, path, Access.FULL, ConversationContextRequest.Sources.NONE))
                .get()
                .extracting(node -> node.path("title").asString())
                .isEqualTo("ok⟦U+202E⟧done");
    }

    @Test
    void shouldMarkHiddenCharactersAtEveryDepthOfAResource() {
        var json = new JsonMapper();
        var raw = """
                {"items": [{"title": "a%1$s", "count": 2}, "b%1$s", ["c%1$s", null]], "author": {"name": "d%1$s"}}
                """;
        var held = json.readTree(raw.formatted(ch(0x202E)));
        var before = held.deepCopy();

        assertThat(resource(held)).isEqualTo(json.readTree(raw.formatted("⟦U+202E⟧")));
        assertThat(held).as("the source keeps its own copy").isEqualTo(before);
        assertThat(resource(json.valueToTree("e" + ch(0x202E)))).isEqualTo(json.valueToTree("e⟦U+202E⟧"));
        assertThat(resource(json.valueToTree("plain"))).isEqualTo(json.valueToTree("plain"));
        assertThat(resource(json.valueToTree(17))).isEqualTo(json.valueToTree(17));
    }

    private JsonNode resource(JsonNode held) {
        var reader = mock(ContentSource.class);
        var path = "inputs/context/merge_readiness/17.json";
        when(reader.read(1, 2, path, ConversationContextRequest.Sources.NONE)).thenReturn(Optional.of(held));
        return builder(reader)
                .read(1, 2, path, Access.FULL, ConversationContextRequest.Sources.NONE)
                .orElseThrow();
    }

    @Test
    void rejectsCollidingSourcesAndPathsOutsideTheDeclaredRoot() {
        assertThatThrownBy(() -> builder(
                                source("inputs/context/one.json", new byte[0]),
                                source("inputs/context/one.json", new byte[0]))
                        .build(request))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder(source("outside.json", new byte[0])).build(request))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void preservesOtherContextWhenAnOptionalSourceFails() {
        ContentSource failed = new ContentSource() {
            @Override
            public boolean supports(ConversationContextRequest request) {
                return true;
            }

            @Override
            public boolean required() {
                return false;
            }

            @Override
            public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
                throw new IllegalStateException("unavailable");
            }
        };
        assertThat(builder(failed, source("inputs/context/available.json", new byte[0]))
                        .build(request))
                .containsOnlyKeys("inputs/context/available.json");
    }

    @Test
    void shouldReadOnlyAResourceOwnedByOneInstalledSource() {
        var reader = mock(ContentSource.class);
        var path = "inputs/context/merge_readiness/17.json";
        var detail = JsonMapper.builder().build().createObjectNode().put("status", "FOUND");
        when(reader.read(1, 2, path, ConversationContextRequest.Sources.NONE)).thenReturn(Optional.of(detail));
        var contexts = builder(reader, mock(ContentSource.class));
        assertThat(contexts.read(1, 2, path, Access.FULL, ConversationContextRequest.Sources.NONE))
                .contains(detail);
        assertThat(contexts.read(
                        1, 2, "inputs/context/unknown.json", Access.FULL, ConversationContextRequest.Sources.NONE))
                .isEmpty();
    }

    @Test
    void shouldRejectAResourceClaimedByTwoSources() {
        var first = mock(ContentSource.class);
        var second = mock(ContentSource.class);
        var path = "inputs/context/merge_readiness/17.json";
        var detail = JsonMapper.builder().build().createObjectNode().put("status", "FOUND");
        when(first.read(1, 2, path, ConversationContextRequest.Sources.NONE)).thenReturn(Optional.of(detail));
        when(second.read(1, 2, path, ConversationContextRequest.Sources.NONE)).thenReturn(Optional.of(detail));
        assertThatThrownBy(() ->
                        builder(first, second).read(1, 2, path, Access.FULL, ConversationContextRequest.Sources.NONE))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldSkipUnsupportedConversationSources() {
        var unsupported = mock(ContentSource.class);
        assertThat(builder(unsupported).build(request)).isEmpty();
        verify(unsupported, never()).contribute(any(), any());
    }

    @Test
    void shouldPropagateARequiredConversationSourceFailure() {
        var failure = new IllegalStateException("required source unavailable");
        ContentSource required = new ContentSource() {
            @Override
            public boolean supports(ConversationContextRequest request) {
                return true;
            }

            @Override
            public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
                throw failure;
            }
        };
        assertThatThrownBy(() -> builder(required).build(request)).isSameAs(failure);
    }

    @Test
    void shouldLimitSlackWorkspaceSourcesToThePracticeCatalogAndWorkspaceName() {
        assertThat(WorkspaceContextBuilder.WORKSPACE_SOURCES)
                .isEqualTo(Set.of(PracticeCatalogContentSource.class, WorkspaceContentSource.class));
    }

    private enum GrantCategory {
        GOALS_AND_AGREEMENTS,
        EARLIER_DECISIONS,
        RECENT_REQUEST_STATUS_AND_RESULTS,
        ANSWER_PREFERENCES
    }

    /**
     * To add a source to the grant, name its category here.
     * Add a case to {@code SlackTurnDocumentsIntegrationTest} that shows a granted Slack turn reads it.
     */
    @Test
    void shouldAddOnlySourcesThatATestNamesToTheSlackGrant() {
        Map<Class<? extends ContentSource>, GrantCategory> namedCategories = Map.of();

        assertThat(WorkspaceContextBuilder.GRANTED_ADDITIONS).isEqualTo(namedCategories.keySet());
    }
}
