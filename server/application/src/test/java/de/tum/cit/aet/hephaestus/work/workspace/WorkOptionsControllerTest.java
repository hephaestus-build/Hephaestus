package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources.Source;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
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
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkOptionsControllerTest extends BaseUnitTest {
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
        var sources = new MemberWorkSources(scm, boards, choices, access, mock(AccountIdentityQuery.class), providers);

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
                providers);
        var controller = new WorkOptionsController(
                sources,
                new IntegrationManifestRegistry(List.of(new SlackManifest(mock()), new OutlineManifest())),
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
        when(connections.activeSources(31L))
                .thenReturn(List.of(
                        new Source(1L, IdentityProviderType.SLACK, chat, "T1"),
                        new Source(2L, IdentityProviderType.OUTLINE, "https://other.example.test", "D1")));
        when(connections.activeSources(32L))
                .thenReturn(List.of(
                        new Source(3L, IdentityProviderType.SLACK, chat, "T2"),
                        new Source(4L, IdentityProviderType.OUTLINE, docs, "D1")));

        assertThat(controller.options(sources.visible(31L, 7L)).kinds())
                .extracting(WorkOptionsDTO.WorkOptionDTO::kind)
                .containsExactly("chat.thread");
        var document = controller.options(sources.visible(32L, 7L)).kinds().getFirst();
        assertThat(document.peopleRoles()).containsExactly("AUTHOR", "EDITOR");
        assertThat(document.roles()).containsExactly(AboutRole.AUTHOR);
        assertThat(controller.options(sources.visible(32L, 7L)).kinds())
                .extracting(WorkOptionsDTO.WorkOptionDTO::kind)
                .containsExactly("docs.document");
    }

    @Test
    void shouldKeepScheduledEventsAndOnlyTheCopiesAndEventsOfThisProvider() {
        var controller = new WorkOptionsController(
                mock(MemberWorkSources.class),
                new IntegrationManifestRegistry(List.of(new GitLabManifest(), new SlackManifest(mock()))),
                new ItemDescriptorRegistry(List.of(
                        new ThreadItemDescriptor(),
                        new PullRequestItemDescriptor(),
                        new PullRequestReviewItemDescriptor(),
                        new RepositoryItemDescriptor(),
                        new FileItemDescriptor(),
                        new IssueItemDescriptor())));
        var rows = controller
                .options(Map.of(IntegrationKind.SLACK, List.of(), IntegrationKind.GITLAB, List.of()))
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
        assertThat(merge.group()).isEqualTo("Code changes");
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
        assertThat(thread.peopleRoles()).containsExactly("AUTHOR", "PARTICIPANT");
        assertThat(thread.roles()).containsExactly(AboutRole.AUTHOR);
        assertThat(thread.part().many()).isEqualTo("messages");
        assertThat(thread.events()).extracting(WorkEventDTO::key).containsExactly("chat.thread.settled");
        assertThat(thread.onWork()).isEmpty();
    }
}
