package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources.Source;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.manifest.OutlineManifest;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.work.integrations.slack.manifest.SlackManifest;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.UnlinkedToolReader;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
import de.tum.cit.aet.hephaestus.work.workspace.WorkTypeDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class ToolWorkTypesTest extends BaseUnitTest {
    // Borrow a registration distinct from Outline. The test needs no new persisted provider value.
    private static final IntegrationKind QUILLROOM = QuillroomWork.KIND;

    @Test
    void shouldRequireRepositoryAccessAndPersonalPermissionForBoardSubmissions() {
        var scm = mock(WorkspaceSources.class);
        var providers = mock(IdentityProviderLookup.class);
        String url = "https://gitlab.example.test";
        when(scm.activeSources(31L))
                .thenReturn(List.of(
                        new Source(1L, IdentityProviderType.GITLAB, url, ""),
                        new Source(2L, IdentityProviderType.GITLAB, "https://private.example.test", ""),
                        new Source(3L, IdentityProviderType.GITLAB, url, "")));
        var access = mock(RepositoryReadAccess.class);
        when(access.features(31L, 7L))
                .thenReturn(Map.of(new RepositoryReadAccess.Source(3, 42), RepositoryReadAccess.Feature.ALL));
        when(access.features(31L, 9L))
                .thenReturn(Map.of(
                        new RepositoryReadAccess.Source(3, 42),
                        RepositoryReadAccess.Feature.ALL,
                        new RepositoryReadAccess.Source(1, 42),
                        RepositoryReadAccess.Feature.ALL));
        var boards = mock(BoardSubmissions.class);
        when(boards.permitted(31L)).thenReturn(List.of(IntegrationKind.FIGMA));
        var choices = mock(BoardReviewChoices.class);
        when(choices.forReview(31L, 7L)).thenReturn(BoardReviewChoices.Answer.NOT_PERMITTED);
        when(choices.forReview(31L, 9L)).thenReturn(BoardReviewChoices.Answer.NOT_PERMITTED);
        when(choices.forReview(31L, 8L)).thenReturn(BoardReviewChoices.Answer.PERMITTED);
        var sources = new MemberWorkSources(
                scm,
                boards,
                choices,
                access,
                mock(AccountIdentityQuery.class),
                providers,
                List.of(),
                mock(SyncConnections.class));

        assertThat(sources.visible(31L, 7L).keySet()).containsExactly(IntegrationKind.GITLAB);
        var first = ProviderReference.Origin.connection(1L, IntegrationKind.GITLAB, url)
                .tool(null, false);
        var second = ProviderReference.Origin.connection(3L, IntegrationKind.GITLAB, url)
                .tool(null, false);
        assertThat(sources.visible(31L, 7L).get(IntegrationKind.GITLAB)).containsExactly(second);
        assertThat(sources.visible(31L, 9L).get(IntegrationKind.GITLAB)).containsExactlyInAnyOrder(first, second);
        assertThat(sources.visible(31L, 8L).keySet()).containsExactly(IntegrationKind.FIGMA);
    }

    @Test
    void shouldOnlyOfferTheMembersLinkedTeamAndServerInEachWorkspace() {
        var identities = mock(AccountIdentityQuery.class);
        var providers = mock(IdentityProviderLookup.class);
        var connections = mock(WorkspaceSources.class);
        var sources = new MemberWorkSources(
                connections,
                mock(BoardSubmissions.class),
                mock(BoardReviewChoices.class),
                mock(RepositoryReadAccess.class),
                identities,
                providers,
                List.of(),
                mock(SyncConnections.class));
        var types = new ToolWorkTypes(new ItemDescriptorRegistry(List.of(new DocumentItemDescriptor())));
        var chat = "https://slack.com";
        var docs = "https://docs.example.test";
        when(identities.activeLinksForAccount(7L))
                .thenReturn(List.of(
                        new AccountIdentityQuery.IdentityView(1L, 10L, "user", "T1"),
                        new AccountIdentityQuery.IdentityView(2L, 20L, "author", "D1")));
        when(providers.requireByIds(Set.of(10L, 20L)))
                .thenReturn(Map.of(
                        10L, new IdentityProviderLookup.Provider(10L, IdentityProviderType.SLACK, chat),
                        20L, new IdentityProviderLookup.Provider(20L, IdentityProviderType.OUTLINE, docs)));
        when(connections.activeSources(31L))
                .thenReturn(List.of(
                        new Source(1L, IdentityProviderType.SLACK, chat, "T1"),
                        new Source(2L, IdentityProviderType.OUTLINE, "https://other.example.test", "D1")));
        when(connections.activeSources(32L))
                .thenReturn(List.of(
                        new Source(3L, IdentityProviderType.SLACK, chat, "T2"),
                        new Source(4L, IdentityProviderType.OUTLINE, docs, "D1")));

        assertThat(sources.visible(31L, 7L).keySet()).containsExactly(IntegrationKind.SLACK);
        assertThat(sources.visible(32L, 7L).keySet()).containsExactly(IntegrationKind.OUTLINE);
        var document = types.of(new OutlineManifest()).getFirst();
        assertThat(document.peopleRoles()).containsExactly("AUTHOR", "EDITOR");
        assertThat(document.roles()).containsExactly(AboutRole.AUTHOR);
    }

    @Test
    void shouldKeepScheduledEventsAndOnlyTheCopiesAndEventsOfThisProvider() {
        var types = new ToolWorkTypes(new ItemDescriptorRegistry(List.of(
                new ThreadItemDescriptor(),
                new PullRequestItemDescriptor(),
                new PullRequestReviewItemDescriptor(),
                new RepositoryItemDescriptor(),
                new FileItemDescriptor(),
                new IssueItemDescriptor())));
        var rows = types.of(new GitLabManifest());
        var merge = rows.stream()
                .filter(row -> row.kind().equals("scm.pull_request"))
                .findFirst()
                .orElseThrow();
        assertThat(rows.stream()
                        .filter(row -> row.kind().equals("scm.repository"))
                        .findFirst()
                        .orElseThrow()
                        .name()
                        .one())
                .isEqualTo("project");
        assertThat(new PullRequestItemDescriptor().words().name().many()).isEqualTo("work");
        assertThat(new PullRequestReviewItemDescriptor().words().name().one()).isEqualTo("review");
        assertThat(merge.group()).isEqualTo("Code changes");
        assertThat(merge.name().many()).isEqualTo("merge requests");
        assertThat(merge.onWork()).containsExactly(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE);
        assertThat(merge.events())
                .extracting(WorkEventDTO::key)
                .contains(ScmItemEvents.PULL_REQUEST_OPENED.value())
                .doesNotContain(ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED.value());
        var thread = types.of(new SlackManifest(mock())).getFirst();
        assertThat(thread.peopleRoles()).containsExactly("AUTHOR", "PARTICIPANT");
        assertThat(thread.roles()).containsExactly(AboutRole.AUTHOR);
        assertThat(thread.part().many()).isEqualTo("messages");
        assertThat(thread.events()).extracting(WorkEventDTO::key).containsExactly("chat.thread.settled");
        assertThat(thread.onWork()).isEmpty();
    }

    @Test
    void shouldUseTheSameDocumentDescriptorForToolsWithDifferentEvents() {
        var editor = new Quillroom();
        var outline = new OutlineManifest();
        var descriptors = new ItemDescriptorRegistry(List.of(new DocumentItemDescriptor()));
        var handlers = List.of(
                handler(QUILLROOM, "publication"), handler(QUILLROOM, "revision"), handler(outline.kind(), "document"));
        var validator = new ReviewContractValidator(descriptors, handlers);
        assertThat(validator.validateContribution(editor)).isEmpty();
        assertThat(validator.validateContribution(outline)).isEmpty();

        var types = new ToolWorkTypes(descriptors);
        var chapter = types.of(editor).getFirst();
        assertThat(chapter.kind()).isEqualTo(DocumentEvents.DOCUMENT.value());
        assertThat(chapter.key()).isEqualTo("quillroom.chapter");
        assertThat(chapter.name().one()).isEqualTo("chapter");
        assertThat(chapter.part().one()).isEqualTo("section");
        assertThat(chapter.events())
                .extracting(WorkEventDTO::key)
                .containsExactly(DocumentEvents.PUBLISHED.value(), DocumentEvents.UPDATED.value());
        assertThat(chapter.onWork()).isEmpty();

        var document = types.of(outline).getFirst();
        assertThat(document.key()).isEqualTo("outline.document");
        assertThat(document.name().one()).isEqualTo("document");
        assertThat(document.events()).extracting(WorkEventDTO::key).contains(DocumentEvents.ARCHIVED.value());
    }

    @Test
    void shouldListAToolWithoutLinkedAccountsOnlyByItsOwnActiveConnectionHere() {
        var stored = mock(SyncConnections.class);
        var ended = source(31L, 2L, QUILLROOM, ConnectionState.DISCONNECTED);
        when(stored.findForSync(31L, 1L)).thenReturn(Optional.of(source(31L, 1L, QUILLROOM, ConnectionState.ACTIVE)));
        when(stored.findForSync(31L, 2L)).thenReturn(Optional.of(ended));
        when(stored.findForSync(31L, 3L))
                .thenReturn(Optional.of(source(31L, 3L, IntegrationKind.OUTLINE, ConnectionState.ACTIVE)));
        var reader = mock(UnlinkedToolReader.class);
        when(reader.kind()).thenReturn(QUILLROOM);
        var origins = LongStream.rangeClosed(1, 4)
                .mapToObj(id -> ProviderReference.Origin.connection(id, QUILLROOM, null))
                .toList();
        when(reader.connections(anyLong(), eq(7L))).thenReturn(origins);
        var sources = new MemberWorkSources(
                mock(WorkspaceSources.class),
                mock(BoardSubmissions.class),
                mock(BoardReviewChoices.class),
                mock(RepositoryReadAccess.class),
                mock(AccountIdentityQuery.class),
                mock(IdentityProviderLookup.class),
                List.of(reader),
                stored);

        assertThat(sources.visible(31L, 7L))
                .containsExactly(Map.entry(QUILLROOM, List.of(origins.getFirst().tool(null, false))));
        assertThat(sources.visible(32L, 7L)).isEmpty();
        assertThat(sources.visible(31L, 8L)).isEmpty();
    }

    private static SyncConnections.Source source(
            long workspace, long connection, IntegrationKind kind, ConnectionState state) {
        return new SyncConnections.Source(workspace, connection, kind, state, null, 1L, null);
    }

    private static EventHandler handler(IntegrationKind tool, String eventName) {
        var handler = mock(EventHandler.class);
        when(handler.tool()).thenReturn(tool.path());
        when(handler.eventName()).thenReturn(eventName);
        return handler;
    }

    private static final class Quillroom implements IntegrationManifest {
        @Override
        public IntegrationKind kind() {
            return QUILLROOM;
        }

        @Override
        public Capabilities capabilities() {
            return CapabilitiesFixture.declaring(Set.of(Capability.WEBHOOK_INGEST));
        }

        @Override
        public List<WorkType> workTypes() {
            return List.of(new WorkType("chapter", DocumentEvents.DOCUMENT));
        }

        @Override
        public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
            return new ItemDescriptor.Words("chapter", "chapters");
        }

        @Override
        public ReviewContribution reviewContribution() {
            return new ReviewContribution(
                    Set.of(DocumentEvents.DOCUMENT),
                    Map.of(DocumentEvents.PUBLISHED, Set.of("publication"), DocumentEvents.UPDATED, Set.of("revision")),
                    Map.of());
        }
    }
}
