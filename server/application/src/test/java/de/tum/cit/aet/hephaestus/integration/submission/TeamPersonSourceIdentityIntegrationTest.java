package de.tum.cit.aet.hephaestus.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.IdentityRestrictionService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Note;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.integration.submission.adapter.TeamPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Who owns the person attribution of a team's submitted item, and when a submitter stops a review of it. The work stays
 * with the team: only a submitter whose own shared note a review reads is attributed.
 */
class TeamPersonSourceIdentityIntegrationTest extends BaseIntegrationTest {

    private static final String BOARD = "team.board";
    private static final String TEAM_KEY = "T-TEAM-1";

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private TeamPersonSourceIdentityContributor contributor;

    @Autowired
    private List<PersonSourceIdentityContributor> owners;

    @Autowired
    private List<SnapshotIndexer> indexers;

    @Autowired
    private ReviewMemberAiPolicy policy;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private IdentityProviderRepository providers;

    private Workspace course;
    private long submitter;
    private UUID team;
    private String subject;
    private long providerId;
    private PersonIdentity identity;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        submitter = member(course);
        team = team(course, submitter);
        providerId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")))
                .getId());
        subject = "U-" + UUID.randomUUID();
        link(submitter);
        identity = new PersonIdentity(providerId, subject, TEAM_KEY);
    }

    @Test
    void shouldAttributeTheSubmitterOfASharedNoteAndSuppressNothingWhileNoErasureIsRecorded() {
        var item = submit(submitter, true).itemId();

        assertThat(contributor.identitiesForSource(id(course), BOARD, item)).containsExactly(identity);
        assertThat(suppression.isSourceSuppressed(id(course), BOARD, item)).isFalse();
    }

    @Test
    void shouldSuppressOnlyTheItemWhoseSharedNoteBelongsToAPersonUnderErasure() {
        long other = member(course);
        addToTeam(course, team, other);
        var noted = submit(submitter, true).itemId();
        var unshared = submit(submitter, false).itemId();
        var othersItem = submit(other, true).itemId();
        restrict(identity);

        var suppressed = suppression.suppressedSources(id(course), BOARD, List.of(noted, unshared, othersItem));

        assertThat(suppressed).containsExactly(noted);
        assertThat(suppression.isSourceSuppressed(id(course), BOARD, noted)).isTrue();
    }

    @Test
    void shouldNotSuppressTheItemOfABlockedSubmitterWhoseIdentityIsNotErased() {
        var item = submit(submitter, true).itemId();
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", submitter);

        assertThat(contributor.identitiesForSource(id(course), BOARD, item)).containsExactly(identity);
        assertThat(suppression.isSourceSuppressed(id(course), BOARD, item)).isFalse();
    }

    /** The erasure deletes the note first and then removes the submitter: nothing is left to attribute. */
    @Test
    void shouldAttributeNobodyWhenTheSubmitterWasErased() {
        var submitted = submit(submitter, true);
        restrict(identity);
        jdbc.update("DELETE FROM team_context WHERE version_id = ?", submitted.versionId());
        jdbc.update("UPDATE team_item_version SET submitted_by = NULL WHERE id = ?", submitted.versionId());

        assertThat(contributor.identitiesForSource(id(course), BOARD, submitted.itemId()))
                .isEmpty();
        assertThat(suppression.isSourceSuppressed(id(course), BOARD, submitted.itemId()))
                .isFalse();
    }

    @Test
    void shouldAttributeNobodyWhenTheNoteIsNotSharedWithReview() {
        var item = submit(submitter, false).itemId();
        restrict(identity);

        assertThat(contributor.identitiesForSource(id(course), BOARD, item)).isEmpty();
        assertThat(suppression.isSourceSuppressed(id(course), BOARD, item)).isFalse();
    }

    @Test
    void shouldAttributeNobodyWhenTheSubmitterHasNoIdentity() {
        long withoutIdentity = member(course);
        addToTeam(course, team, withoutIdentity);
        var item = submit(withoutIdentity, true).itemId();

        assertThat(contributor.identitiesForSource(id(course), BOARD, item)).isEmpty();
        assertThat(suppression.isSourceSuppressed(id(course), BOARD, item)).isFalse();
    }

    @Test
    void shouldNotShowAnItemToAnotherWorkspaceOrAnotherKind() {
        var item = submit(submitter, true).itemId();
        var otherCourse = workspace("other-course");
        restrict(identity);

        assertThat(contributor.identitiesForSource(id(otherCourse), BOARD, item))
                .isEmpty();
        assertThat(contributor.identitiesForSource(id(course), "team.model", item))
                .isEmpty();
        assertThat(suppression.isSourceSuppressed(id(otherCourse), BOARD, item)).isFalse();
    }

    @Test
    void shouldFreezeNoSourceOfAPersonUnderErasure() {
        submit(submitter, true);

        assertThat(contributor.sourceIds(new PersonScope(submitter, List.of(identity), List.of())))
                .isEmpty();
        assertThat(contributor.scope()).isEqualTo(PersonSourceScope.TEAM_ITEMS);
    }

    /** A team kind that no indexer reads and the contributor does not list was never submitted: it has no owner. */
    @Test
    void shouldRefuseAnUnownedTeamKindAsAnItemKindWithoutAnOwner() {
        assertThatThrownBy(() -> suppression.isSourceSuppressed(id(course), "team.unlisted", 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No person source attribution owner");
    }

    @Test
    void shouldOwnEveryKindThatASnapshotIndexerReadsWithExactlyOneOwner() {
        Set<String> read = new TreeSet<>();
        for (var indexer : indexers)
            indexer.kinds().stream().map(ItemKind::value).forEach(read::add);

        assertThat(read).isNotEmpty();
        for (String kind : read) {
            assertThat(owners.stream().filter(owner -> owner.itemKinds().contains(kind)))
                    .as(kind)
                    .hasSize(1);
        }
    }

    /** The claim cancels a job with a suppressed assignment as erased, the way it does a job under erasure. */
    @Test
    void shouldCountAnAssignmentOnTheItemOfAPersonUnderErasureAsSuppressed() {
        var item = submit(submitter, true).itemId();
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(job, id(course));
        var assignment = mock(ReviewAssignmentSnapshot.class);
        when(assignment.item()).thenReturn(new ItemRef(id(course), 1L, new ItemKind(BOARD), item, null, null));

        assertThat(policy.hasSuppressedAssignment(job, List.of(assignment))).isFalse();

        restrict(identity);

        assertThat(policy.hasSuppressedAssignment(job, List.of(assignment))).isTrue();
    }

    private void restrict(PersonIdentity person) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind)"
                        + " VALUES (?,?,?,?,'ERASED')",
                UUID.randomUUID(),
                person.providerId(),
                person.subject(),
                person.teamKey());
    }

    private void link(long account) {
        jdbc.update("""
                INSERT INTO identity(account_id,provider_id,provider_user_key,team_key,linked_at,linked_via)
                VALUES (?,?,?,?,now(),'MANUAL')
                """, account, providerId, subject, TEAM_KEY);
    }

    private Submitted submit(long sender, boolean sharedWithReview) {
        try {
            var document = new ClassPathResource("team-review/figma-v1.json").getContentAsByteArray();
            return submissions.submit(
                    new Sender(id(course), team, sender),
                    CaptureRoute.PLUGIN_CAPTURE,
                    new Draft(
                            null,
                            new ItemKind(BOARD),
                            "figma-selection/1",
                            document,
                            "Cup return",
                            new Note("Why", sharedWithReview),
                            null),
                    UUID.randomUUID());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Workspace workspace(String name) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return account;
    }

    private UUID team(Workspace workspace, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        addToTeam(workspace, id, account);
        return id;
    }

    private void addToTeam(Workspace workspace, UUID teamId, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(workspace),
                teamId,
                account);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
