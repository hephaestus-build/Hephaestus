package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup.WorkspaceSources;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup.WorkspaceSources.Source;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabManifest;
import de.tum.cit.aet.hephaestus.context.integrations.slack.declaration.SlackManifest;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ToolWorkTypesTest extends BaseUnitTest {
    @Test
    void figmaConnectionAndPrivateSubmissionsAreIndependentSources() {
        var connections = mock(WorkspaceSources.class);
        var boards = mock(BoardSubmissions.class);
        var choices = mock(BoardReviewChoices.class);
        var sources = new MemberWorkSources(
                connections,
                boards,
                choices,
                mock(RepositoryReadAccess.class),
                mock(AccountIdentityQuery.class),
                mock(IdentityProviderLookup.class));
        String origin = "https://www.figma.com";
        when(connections.activeSources(31L))
                .thenReturn(List.of(new Source(4L, IdentityProviderType.FIGMA, origin, "")));
        when(boards.permitted(31L)).thenReturn(List.of(IntegrationKind.FIGMA));
        when(choices.forReview(31L, 7L)).thenReturn(BoardReviewChoices.Answer.NOT_PERMITTED);
        when(choices.forReview(31L, 8L)).thenReturn(BoardReviewChoices.Answer.PERMITTED);
        when(boards.permitted(32L)).thenReturn(List.of());
        when(connections.activeSources(32L)).thenReturn(List.of());
        var connected = ProviderReference.Origin.connection(4L, IntegrationKind.FIGMA, origin)
                .tool(null, false);
        var submitted =
                ProviderReference.Origin.submission(IntegrationKind.FIGMA).tool(null, false);
        assertThat(sources.visible(31L, 7L).get(IntegrationKind.FIGMA)).containsExactly(connected);
        assertThat(sources.visible(31L, 8L).get(IntegrationKind.FIGMA)).containsExactly(connected, submitted);
        assertThat(sources.visible(32L, 8L)).isEmpty();
    }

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
    }

    @Test
    void shouldNameEachKindInTheWordsOfItsToolWithTheEventsThatTheToolSends() {
        var rows = ToolWorkTypes.of(new GitLabManifest());
        assertThat(rows)
                .extracting(WorkTypeDTO::kind, row -> row.name().many())
                .containsExactly(
                        tuple("gitlab.merge_request", "merge requests"),
                        tuple("gitlab.work_item", "issues"),
                        tuple("gitlab.project", "projects"));
        assertThat(rows.getFirst().events())
                .extracting(WorkEventDTO::key)
                .contains(EventType.OPENED.wire())
                .doesNotContain(EventType.CI_COMPLETED.wire());
        assertThat(ToolWorkTypes.of(new SlackManifest(mock())).getFirst().events())
                .extracting(WorkEventDTO::key)
                .containsExactly("settled");
    }
}
