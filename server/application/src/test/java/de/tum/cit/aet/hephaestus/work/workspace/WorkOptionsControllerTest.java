package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.outline.manifest.OutlineManifest;
import de.tum.cit.aet.hephaestus.work.provider.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.slack.manifest.SlackManifest;
import de.tum.cit.aet.hephaestus.work.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkOptionsControllerTest extends BaseUnitTest {
    @Test
    void shouldRequireRepositoryAccessAndPersonalPermissionForBoardSubmissions() {
        var scm = mock(ActiveConnections.class);
        var connection = mock(ActiveConnection.class);
        when(connection.kind()).thenReturn(IntegrationKind.GITLAB);
        when(scm.findActive(31L)).thenReturn(Optional.of(connection));
        var access = mock(RepositoryReadAccess.class);
        when(access.confirmedFor(31L, 7L)).thenReturn(Set.of(42L));
        var boards = mock(BoardSubmissions.class);
        when(boards.permitted(31L)).thenReturn(List.of(IntegrationKind.FIGMA));
        var choices = mock(BoardReviewChoices.class);
        when(choices.forReview(31L, 7L)).thenReturn(BoardReviewChoices.Answer.NOT_PERMITTED);
        when(choices.forReview(31L, 8L)).thenReturn(BoardReviewChoices.Answer.PERMITTED);
        var sources = new MemberWorkSources(
                scm,
                mock(ConnectedProvider.class),
                boards,
                choices,
                access,
                mock(AccountIdentityQuery.class),
                mock(IdentityProviderLookup.class));

        assertThat(sources.visible(31L, 7L)).containsExactly(IntegrationKind.GITLAB);
        assertThat(sources.visible(31L, 8L)).containsExactly(IntegrationKind.FIGMA);
    }

    @Test
    void shouldOnlyOfferTheMembersLinkedTeamAndServerInEachWorkspace() {
        var identities = mock(AccountIdentityQuery.class);
        var providers = mock(IdentityProviderLookup.class);
        var connections = mock(ConnectedProvider.class);
        var sources = new MemberWorkSources(
                mock(ActiveConnections.class),
                connections,
                mock(BoardSubmissions.class),
                mock(BoardReviewChoices.class),
                mock(RepositoryReadAccess.class),
                identities,
                providers);
        var controller = new WorkOptionsController(
                sources,
                new IntegrationManifestRegistry(List.of(new SlackManifest(), new OutlineManifest())),
                new ItemDescriptorRegistry(List.of(new ThreadItemDescriptor(), new DocumentItemDescriptor())));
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
        when(connections.findLinkable(31L))
                .thenReturn(List.of(
                        new ConnectedProvider.LinkableConnection(
                                1L, IntegrationKind.SLACK, true, chat, "T1", "Design", null),
                        new ConnectedProvider.LinkableConnection(
                                2L,
                                IntegrationKind.OUTLINE,
                                true,
                                "https://other.example.test",
                                "D1",
                                null,
                                "Private handbook")));
        when(connections.findLinkable(32L))
                .thenReturn(List.of(
                        new ConnectedProvider.LinkableConnection(
                                3L, IntegrationKind.SLACK, true, chat, "T2", "Private team", null),
                        new ConnectedProvider.LinkableConnection(
                                4L, IntegrationKind.OUTLINE, true, docs, "D1", null, "Handbook")));

        assertThat(controller.options(sources.visible(31L, 7L)).kinds())
                .extracting(WorkOptionsDTO.WorkOptionDTO::kind)
                .containsExactly("chat.thread");
        assertThat(controller.options(sources.visible(32L, 7L)).kinds())
                .extracting(WorkOptionsDTO.WorkOptionDTO::kind)
                .containsExactly("docs.document");
    }

    @Test
    void shouldKeepScheduledEventsAndOnlyTheCopiesAndEventsOfThisProvider() {
        var controller = new WorkOptionsController(
                mock(MemberWorkSources.class),
                new IntegrationManifestRegistry(List.of(new GitLabManifest(), new SlackManifest())),
                new ItemDescriptorRegistry(List.of(
                        new ThreadItemDescriptor(),
                        new PullRequestItemDescriptor(),
                        new PullRequestReviewItemDescriptor(),
                        new RepositoryItemDescriptor(),
                        new FileItemDescriptor(),
                        new IssueItemDescriptor())));
        var rows = controller
                .options(Set.of(IntegrationKind.SLACK, IntegrationKind.GITLAB))
                .kinds();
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
        assertThat(merge.name().many()).isEqualTo("merge requests");
        assertThat(merge.onWork()).containsExactly(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE);
        assertThat(merge.events())
                .extracting(WorkEventDTO::key)
                .contains(ScmItemEvents.PULL_REQUEST_OPENED.value())
                .doesNotContain(ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED.value());
        var thread = rows.stream()
                .filter(row -> row.kind().equals("chat.thread"))
                .findFirst()
                .orElseThrow();
        assertThat(thread.part().many()).isEqualTo("messages");
        assertThat(thread.events()).extracting(WorkEventDTO::key).containsExactly("chat.thread.settled");
        assertThat(thread.onWork()).isEmpty();
    }
}
