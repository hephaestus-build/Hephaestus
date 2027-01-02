package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.token;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withProviderAccountId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRowFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmMonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories.Monitored;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabProjectDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkItemDescriptor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

abstract class ScmManifestContractTest extends ItemReadContractTest implements EventIntakeContract {
    @Override
    public abstract IntegrationManifest manifest();

    private final ActiveConnections connections = mock(ActiveConnections.class, CALLS_REAL_METHODS);
    private final StoredWorkReader stored = mock(StoredWorkReader.class);
    private final ScmItemAccess items = mock(ScmItemAccess.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final ScmRepositoryAccess access = new ScmRepositoryAccess(connections, stored, providers);

    private static ActiveConnection source(Connection connection, String serverUrl) {
        return withProviderAccountId(
                token(connection.getKind(), connection.getId(), serverUrl), connection.getProviderAccountId());
    }

    private StoredRepository monitoredRepository(Connection connection) {
        when(providers.findById(1L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        1L, connection.getKind().scmProviderType(), origin())));
        when(stored.monitors(WORKSPACE, connection.getId(), SOURCE, false)).thenReturn(true);
        when(connections.findActive(WORKSPACE, connection.getId()))
                .thenReturn(Optional.of(source(connection, origin())));
        return new StoredRepository(SOURCE, 1L, SOURCE, "owner/repo", null, null);
    }

    @Override
    Read readableItem(Connection connection) {
        var repository = monitoredRepository(connection);
        when(stored.repository(SOURCE)).thenReturn(Optional.of(repository));
        var reader = new ScmItemSourceAccess(
                items,
                mock(),
                stored,
                access,
                mock(ScmPersonSourceIdentityContributor.class),
                mock(Removals.class),
                mock(SourceSuppressions.class),
                mock(PersonIdentityResolver.class),
                mock(People.class));
        when(items.rowId(any())).thenReturn(SOURCE);
        return new Read(
                reader,
                github() ? ScmItemEvents.REPOSITORY : ScmItemEvents.PROJECT,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(stored.monitors(WORKSPACE, connection.getId(), SOURCE, false))
                                    .thenReturn(false);
                        case DISCONNECTED ->
                            when(connections.findActive(WORKSPACE, connection.getId()))
                                    .thenReturn(Optional.empty());
                        case FOREIGN_INSTANCE ->
                            when(providers.findById(1L))
                                    .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                                            1L, connection.getKind().scmProviderType(), "https://other.example")));
                        case OTHER_WORKSPACE ->
                            when(stored.monitors(WORKSPACE + 1, connection.getId(), SOURCE, false))
                                    .thenReturn(false);
                    }
                },
                () -> {} /* The reader has no write. */);
    }

    @Test
    void shouldRefuseAMalformedSourceAndARepositoryFromAnotherInstallation() {
        var connection = activeConnection(11L);
        var repository = monitoredRepository(connection);
        assertThatThrownBy(() -> source(connection, "not a server")).isInstanceOf(IllegalArgumentException.class);
        var otherInstallation = source(connection, origin() + "/other");
        when(connections.findActive(WORKSPACE, connection.getId())).thenReturn(Optional.of(otherInstallation));
        when(connections.activeSources(WORKSPACE)).thenReturn(List.of(otherInstallation));

        assertThatThrownBy(() -> access.authorize(WORKSPACE, connection.getId(), repository))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessage("Repository belongs to another provider instance");

        var tool = manifest().kind();
        var queries = mock(ScmItemQueryRepository.class);
        when(queries.repositories(WORKSPACE))
                .thenReturn(List.of(
                        ScmItemRowFixtures.repository(WORKSPACE, 16L, SOURCE, tool.name(), connection.getId())));
        when(stored.repositories(List.of(SOURCE))).thenReturn(List.of(repository));
        when(stored.monitored(WORKSPACE))
                .thenReturn(List.of(new Monitored(5L, connection.getId(), "owner/repo", repository)));
        when(providers.requireByIds(Set.of(1L)))
                .thenReturn(Map.of(1L, new IdentityProviderLookup.Provider(1L, tool.scmProviderType(), origin())));
        var monitored = new ScmMonitoredRepositoryQuery(new ScmItemRows(queries, stored, providers), connections);
        assertThat(monitored.repositories(WORKSPACE)).isEmpty();
        when(connections.activeSources(WORKSPACE)).thenReturn(List.of(source(connection, origin())));
        assertThat(monitored.repositories(WORKSPACE)).containsOnlyKeys(16L);
    }

    @Test
    void shouldDeclareASubmittedReviewAsAnEventOfThePullRequest() {
        var contribution = manifest().reviewContribution();
        if (!github()) {
            assertThat(contribution.observes())
                    .containsExactlyInAnyOrder(
                            ScmItemEvents.PROJECT, ScmItemEvents.MERGE_REQUEST, ScmItemEvents.WORK_ITEM);
            assertThat(contribution.delivers()).containsOnlyKeys(ScmItemEvents.MERGE_REQUEST);
            return;
        }
        assertThat(contribution.observes()).contains(ScmItemEvents.PULL_REQUEST, ScmItemEvents.REPOSITORY);
        assertThat(Objects.requireNonNull(manifest().kinds().get(ItemKind.GITHUB_PULL_REQUEST))
                        .events())
                .containsKey(EventType.REVIEW_SUBMITTED);
    }

    @Test
    void shouldNameEveryActivityThatTheReadsSend() {
        assertThat(manifest().activityWords().stream().map(ActivityWord::code).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(
                        "PULL_REQUEST_OPENED",
                        "PULL_REQUEST_MERGED",
                        "PULL_REQUEST_CLOSED",
                        "REVIEW_APPROVED",
                        "REVIEW_CHANGES_REQUESTED",
                        "REVIEW_COMMENTED",
                        "COMMENTED",
                        "CODE_COMMENTED",
                        "ISSUE_OPENED",
                        "ISSUE_CLOSED");
    }

    /** The number is of work, so its name must not read as a number of comments. */
    @Test
    void shouldNameACountOfCommentsAsWorkWithComments() {
        assertThat(manifest().activityWords().stream()
                        .filter(word -> Set.of("COMMENTED", "CODE_COMMENTED").contains(word.code())))
                .isNotEmpty()
                .allSatisfy(word -> assertThat(word.counted().many())
                        .matches("(pull requests|merge requests|issues) with (code )?comments"));
    }

    @Test
    void shouldDeliverNothingOnAnIssueAndKeepPullRequestCopies() {
        var delivers = manifest().reviewContribution().delivers();
        assertThat(delivers).doesNotContainKey(github() ? ScmItemEvents.ISSUE : ScmItemEvents.WORK_ITEM);
        assertThat(delivers)
                .containsEntry(
                        github() ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.MERGE_REQUEST,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE));
        assertThat(new IssueItemDescriptor().copyCapabilities())
                .as("an issue keeps its private feedback and takes no copy on the work")
                .containsExactlyInAnyOrder(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION);
    }

    private boolean github() {
        return manifest().kind().name().equals("GITHUB");
    }

    @Override
    public List<ItemDescriptor> descriptors() {
        if (!github())
            return List.of(
                    new GitLabMergeRequestDescriptor(), new GitLabWorkItemDescriptor(), new GitLabProjectDescriptor());
        return List.of(new PullRequestItemDescriptor(), new IssueItemDescriptor(), new RepositoryItemDescriptor());
    }
}
