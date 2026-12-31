package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.MemberOrigin;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Whom Hephaestus lets read the work of a GitLab project, from the lists that GitLab gave each workspace. */
class ProjectReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final AtomicLong NATIVE_IDS = new AtomicLong(610_000);

    @Autowired
    private RepositoryReadAccess access;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ProjectMemberRepository members;

    @Autowired
    private ProjectObservationStore observations;

    @Autowired
    private ConnectedProjects connectedProjects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private IdentityProvider gitLab = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private User reader = new User();

    @BeforeEach
    void connectGitLab() {
        gitLab = ensureGitLabProvider();
        reader = user("project-reader");
        workspace = createWorkspace("project-readers", "Readers", "readers", AccountType.ORG, reader);
        connectActivitySource(workspace, gitLab);
    }

    /** GitLab names a member of an invited group too, whom no stored member row names. */
    @Test
    void shouldFollowTheLastCompleteListOfReadersWhenTheProjectIsPrivate() {
        var project = project(ProjectVisibility.PRIVATE);
        connect(workspace, project);
        assertThat(confirmed()).as("no list yet").isEmpty();

        listed(workspace, project, reader);
        assertThat(confirmed()).as("a list that names the reader").containsExactly(project.getId());

        listed(workspace, project);
        assertThat(confirmed()).as("the next list, without the reader").isEmpty();
    }

    @Test
    void shouldNotTakeAStoredMemberForAReaderWhenTheProjectIsPrivate() {
        var project = project(ProjectVisibility.PRIVATE);
        connect(workspace, project);
        completeMembers(project, reader);

        listed(workspace, project);

        assertThat(confirmed()).isEmpty();
    }

    @Test
    void shouldForgetTheReaderOfOneProjectWhenGitLabRemovedTheMember() {
        var left = project(ProjectVisibility.PRIVATE);
        var kept = project(ProjectVisibility.PRIVATE);
        for (var project : List.of(left, kept)) {
            connect(workspace, project);
            completeMembers(project, reader);
            listed(workspace, project, reader);
        }
        assertThat(confirmed()).containsExactlyInAnyOrder(left.getId(), kept.getId());

        transactions.executeWithoutResult(status -> members.deleteMember(left.getId(), id(reader)));

        assertThat(confirmed()).containsExactly(kept.getId());
    }

    @Test
    void shouldConfirmNobodyWhenTheListIsOldOrStoppedOrWasRefused() {
        var old = project(ProjectVisibility.PRIVATE);
        var stopped = project(ProjectVisibility.PRIVATE);
        var refused = project(ProjectVisibility.PRIVATE);
        for (var project : List.of(old, stopped, refused)) {
            connect(workspace, project);
            listed(workspace, project, reader);
        }
        assertThat(confirmed()).containsExactlyInAnyOrder(old.getId(), stopped.getId(), refused.getId());

        jdbc.update(
                "UPDATE gitlab.connected_project SET readers_synced_at = now() - interval '49 hours' WHERE id = ?",
                connected(workspace, old).getId());
        record(workspace, stopped, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        record(workspace, refused, new ReaderListing.NotListable());

        assertThat(confirmed()).isEmpty();
    }

    /** Each workspace reads with its own token, so the list of another workspace proves nothing here. */
    @Test
    void shouldNotUseTheListOfAnotherWorkspace() {
        var project = project(ProjectVisibility.PRIVATE);
        connect(workspace, project);
        var other = createWorkspace("other-project-readers", "Other", "other", AccountType.ORG, reader);
        connectActivitySource(other, gitLab);
        connect(other, project);

        listed(other, project, reader);

        assertThat(confirmed()).as("the workspace without a list").isEmpty();
        assertThat(access.confirmedFor(other.getId(), accountId(reader))).containsExactly(project.getId());
    }

    @Test
    void shouldConfirmForSeveralPeopleOnlyWhenTheListNamesThemAll() {
        var second = user("second-project-reader");
        ensureMembership(workspace, second, Membership.WorkspaceRole.MEMBER);
        var both = project(ProjectVisibility.PRIVATE);
        var one = project(ProjectVisibility.PRIVATE);
        connect(workspace, both);
        connect(workspace, one);
        listed(workspace, both, reader, second);
        listed(workspace, one, reader);
        var accounts = List.of(accountId(reader), accountId(second));

        assertThat(access.confirmedForAll(workspace.getId(), List.of(both.getId(), one.getId()), () -> accounts))
                .containsExactly(both.getId());
    }

    /** No list names every reader of an internal project, but each member whose role reads code is one of them. */
    @Test
    void shouldTakeTheMembersForReadersWhenTheProjectIsInternal() {
        var named = project(ProjectVisibility.INTERNAL);
        var unnamed = project(ProjectVisibility.INTERNAL);
        for (var project : List.of(named, unnamed)) {
            connect(workspace, project);
            record(workspace, project, new ReaderListing.NotListable());
        }
        completeMembers(named, reader);
        completeMembers(unnamed);
        assertThat(confirmed()).containsExactly(named.getId());

        jdbc.update(
                "UPDATE gitlab.connected_project SET proof_access_generation = proof_access_generation + 1 WHERE id = ?",
                connected(workspace, named).getId());

        assertThat(confirmed())
                .as("a list of members does not make up for a proof of an earlier connection")
                .isEmpty();
    }

    @Test
    void shouldApplyTheLevelOfEachFeatureWhenTheProjectIsPublic() {
        var membersOnly = project(ProjectVisibility.PUBLIC);
        membersOnly.setIssuesAccess(ProjectFeatureAccess.DISABLED);
        membersOnly.setMergeRequestsAccess(ProjectFeatureAccess.PRIVATE);
        projects.saveAndFlush(membersOnly);
        featuresWereRead(membersOnly);
        var unknownFiles = project(ProjectVisibility.PUBLIC);
        unknownFiles.setIssuesAccess(ProjectFeatureAccess.DISABLED);
        unknownFiles.setRepositoryAccess(null);
        projects.saveAndFlush(unknownFiles);
        featuresWereRead(unknownFiles);
        for (var project : List.of(membersOnly, unknownFiles)) {
            connect(workspace, project);
            completeMembers(project);
            confirmedPublic(project);
        }
        assertThat(features(membersOnly)).containsExactly(Feature.FILES);
        assertThat(features(unknownFiles)).containsExactly(Feature.CHANGES);

        completeMembers(membersOnly, reader);

        assertThat(features(membersOnly)).containsExactlyInAnyOrder(Feature.CHANGES, Feature.FILES);
    }

    private Set<Long> confirmed() {
        return access.confirmedFor(workspace.getId(), accountId(reader));
    }

    private Set<Feature> features(Project project) {
        return Objects.requireNonNull(access.features(workspace.getId(), accountId(reader))
                .get(new RepositoryReadAccess.Source(
                        WorkspaceTestFixtures.sourceId(workspace.getId()), project.getId())));
    }

    private Project project(ProjectVisibility visibility) {
        var project = new Project();
        project.setNativeId(NATIVE_IDS.incrementAndGet());
        project.setProviderId(Objects.requireNonNull(gitLab.getId()));
        project.setPathWithNamespace("readers/project-" + project.getNativeId());
        project.setName("project-" + project.getNativeId());
        project.setWebUrl("https://gitlab.com/" + project.getPathWithNamespace());
        project.setVisibility(visibility);
        project.setIssuesAccess(ProjectFeatureAccess.ENABLED);
        project.setMergeRequestsAccess(ProjectFeatureAccess.ENABLED);
        project.setRepositoryAccess(ProjectFeatureAccess.ENABLED);
        project = projects.saveAndFlush(project);
        featuresWereRead(project);
        return project;
    }

    /** Without the time of this read, nobody gets access. A save of the test's own copy takes the time away. */
    private void featuresWereRead(Project project) {
        jdbc.update(
                "UPDATE gitlab.project SET feature_access_read_at = statement_timestamp() WHERE id = ?",
                project.getId());
    }

    private void connect(Workspace target, Project project) {
        transactions.executeWithoutResult(status -> assertThat(connectedProjects.add(
                        target.getId(),
                        WorkspaceTestFixtures.sourceId(target.getId()),
                        project.getPathWithNamespace(),
                        project.getNativeId()))
                .isPresent());
    }

    private ConnectedProject connected(Workspace target, Project project) {
        return connected
                .findByWorkspaceIdAndConnectionIdAndNativeId(
                        target.getId(), WorkspaceTestFixtures.sourceId(target.getId()), project.getNativeId())
                .orElseThrow();
    }

    private void confirmedPublic(Project project) {
        jdbc.update(
                "UPDATE gitlab.connected_project c SET repository_visibility_confirmed_at = statement_timestamp(),"
                        + " public_observation_at = statement_timestamp(), proof_connection_id = s.connection_id,"
                        + " proof_access_generation = s.repository_access_generation FROM workspace_source_provider s"
                        + " WHERE s.workspace_id = c.workspace_id AND s.connection_id = c.connection_id"
                        + " AND s.provider_id = c.provider_id AND c.id = ?",
                connected(workspace, project).getId());
    }

    /** A complete list of the project's members, who all have the role Reporter. */
    private void completeMembers(Project project, User... listed) {
        var from = observations.databaseTime();
        transactions.executeWithoutResult(status -> {
            long generation = projects.findById(project.getId()).orElseThrow().getReadersGeneration();
            assertThat(observations.readersListed(project.getId(), from, generation))
                    .isTrue();
            for (var person : listed)
                members.store(project.getId(), id(person), MemberOrigin.DIRECT.name(), "REPORTER", null, null);
        });
    }

    private void listed(Workspace target, Project project, User... readers) {
        record(
                target,
                project,
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(User::getNativeId).collect(Collectors.toSet())));
    }

    private void record(Workspace target, Project project, ReaderListing listing) {
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        target.getId(),
                        connected(target, project).getId(),
                        project.getNativeId(),
                        project.getProviderId()),
                listing);
    }

    private User user(String login) {
        return userRepository.save(TestUserFactory.createUser(NATIVE_IDS.incrementAndGet(), login, gitLab));
    }

    private static long id(User user) {
        return Objects.requireNonNull(user.getId());
    }
}
