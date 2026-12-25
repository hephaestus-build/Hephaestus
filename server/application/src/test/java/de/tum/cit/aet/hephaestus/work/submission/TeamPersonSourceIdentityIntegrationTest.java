package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Note;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.work.submission.adapter.TeamPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Tests team item attribution, restrictions, and the reads that depend on them. */
class TeamPersonSourceIdentityIntegrationTest extends BaseIntegrationTest {

    private static final String BOARD = "team.board";
    private static final String PROVIDER_TEAM_ID = "T-TEAM-1";

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private TeamPersonSourceIdentityContributor contributor;

    @Autowired
    private List<SourcePeople> holders;

    @Autowired
    private List<SnapshotIndexer> indexers;

    @Autowired
    private ReviewMemberAiPolicy policy;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ResultSourceAuthorization authorization;

    @Autowired
    private ReviewJobAssignments jobAssignments;

    @Autowired
    private TeamReviewObservations observations;

    private Workspace course;
    private long submitter;
    private UUID team;
    private long classmate;
    private ReviewIntegrationData.Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", id(course));
        submitter = account(course, WorkspaceRole.MEMBER);
        classmate = account(course, WorkspaceRole.MEMBER);
        team = teams.team(course, submitter, classmate);
    }

    @Test
    void shouldAttributeTheSubmitterAndWithholdTheItemUntilTheRestrictionLifts() {
        var item = submit(null, "figma-v1.json", submitter, true).itemId();
        var identity = linkSlackSubmitter();
        UUID restriction = restrict(identity);

        assertThat(contributor.identitiesForSource(id(course), BOARD, item)).containsExactly(identity);
        assertThat(sources.isSuppressed(id(course), BOARD, item)).isTrue();

        lift(restriction);

        assertThat(contributor.identitiesForSource(id(course), BOARD, item)).containsExactly(identity);
        assertThat(sources.isSuppressed(id(course), BOARD, item)).isFalse();
    }

    @Test
    void shouldWithholdTheItemUntilTheRestrictionOfAnEarlierSubmitterLifts() {
        var first = submit(null, "figma-v1.json", submitter, true);
        var second = submit(first.itemId(), "figma-v2.json", classmate, null);
        UUID restriction = restrict(linkSlackSubmitter());

        assertThat(second.itemId()).isEqualTo(first.itemId());
        assertThat(sources.suppressed(id(course), BOARD, List.of(second.itemId())))
                .containsExactly(second.itemId());

        lift(restriction);
        assertThat(sources.suppressed(id(course), BOARD, List.of(second.itemId())))
                .isEmpty();
    }

    @Test
    void shouldNotSuppressTheItemOfABlockedSubmitter() {
        linkSlackSubmitter();
        var item = submit(null, "figma-v1.json", submitter, true).itemId();
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", submitter);

        assertThat(sources.isSuppressed(id(course), BOARD, item)).isFalse();
    }

    /** The erasure deletes the note first and then removes the submitter. */
    @Test
    void shouldNotSuppressTheItemOfAnErasedSubmitter() {
        var submitted = submit(null, "figma-v1.json", submitter, true);
        restrict(linkSlackSubmitter());
        assertThat(sources.isSuppressed(id(course), BOARD, submitted.itemId())).isTrue();

        jdbc.update("DELETE FROM team_context WHERE version_id = ?", submitted.versionId());
        jdbc.update("UPDATE team_item_version SET submitted_by = NULL WHERE id = ?", submitted.versionId());

        assertThat(contributor.identitiesForSource(id(course), BOARD, submitted.itemId()))
                .isEmpty();
        assertThat(sources.isSuppressed(id(course), BOARD, submitted.itemId())).isFalse();
    }

    @Test
    void shouldNotSuppressAnItemAskedForInAnotherWorkspaceOrKind() {
        var item = submit(null, "figma-v1.json", submitter, true).itemId();
        var otherCourse = data.scenario().workspace();
        restrict(linkSlackSubmitter());

        assertThat(sources.isSuppressed(id(otherCourse), BOARD, item)).isFalse();
        assertThat(sources.isSuppressed(id(course), "team.model", item)).isFalse();
    }

    @Test
    void shouldFreezeNoSourceOfAPersonUnderErasure() {
        var identity = linkSlackSubmitter();
        submit(null, "figma-v1.json", submitter, true);

        assertThat(contributor.sourceIds(new PersonScope(submitter, List.of(identity), List.of())))
                .isEmpty();
        assertThat(contributor.scope()).isEqualTo(PersonSourceScope.TEAM_ITEMS);
    }

    @Test
    void shouldRefuseAnUnownedTeamKindAsAnItemKindWithoutAnOwner() {
        assertThatThrownBy(() -> contributor.identitiesForSource(id(course), "team.unlisted", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unsupported team item kind");
        assertThat(sources.cause(id(course), "team.unlisted", 1L)).isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(sources.suppressed(id(course), "team.unlisted", List.of(1L))).containsExactly(1L);
    }

    @Test
    void shouldOwnEveryKindThatASnapshotIndexerReadsWithExactlyOneOwner() {
        Set<String> read = new TreeSet<>();
        for (var indexer : indexers)
            indexer.kinds().stream().map(ItemKind::value).forEach(read::add);

        assertThat(read).isNotEmpty();
        for (String kind : read) {
            if (new ItemKind(kind).isTeamWork())
                assertThat(contributor.itemKinds()).contains(kind);
            assertThat(holders.stream().filter(holder -> holder.itemKinds().contains(kind)))
                    .as(kind)
                    .hasSize(1);
        }
    }

    @Test
    void shouldWithholdAnAssignmentOnTheItemUntilTheSubmittersRestrictionLifts() {
        var item = submit(null, "figma-v1.json", submitter, true).itemId();
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(job, id(course));
        var some = RuntimeReviewTestData.assignment(null, null);
        var assignment = new ReviewAssignmentSnapshot(
                some.id(),
                new ItemRef(id(course), 1L, new ItemKind(BOARD), item, null, null),
                some.version(),
                some.developerId(),
                some.practiceSlug(),
                some.practice());
        UUID restriction = restrict(linkSlackSubmitter());

        assertThat(policy.suppressedAssignment(job, List.of(assignment)))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        lift(restriction);

        assertThat(policy.suppressedAssignment(job, List.of(assignment))).isNull();
    }

    /** T1: the restricted person submitted the board's only version. */
    @Test
    void shouldWithholdTheTeamsResultsAndRefuseProcessingWhenTheSubmitterOfTheOnlyVersionIsRestricted() {
        var proof = boardProof();
        restrict(link(submitter, false));

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isTrue();
        assertThat(authorization.permitsItem(id(course), proof.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(authorization.permitsItem(id(course), proof.item(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        long staff = account(course, WorkspaceRole.ADMIN);
        resultsRequest(proof.review(), staff).expectStatus().isNotFound().expectBody(Void.class);
        teams.join(course, team, staff, Instant.now());
        // The restriction holds for every reader, the restricted person too.
        for (long reader : List.of(classmate, staff, submitter)) assertWithheld(proof.review(), reader);
        assertThat(assignmentSuppressionReason(proof)).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    @Test
    void shouldWithholdTheObservationOnTheRouteWhenTheStoredKindHasNoOwner() {
        String kind = "team.unowned";
        long work = teams.teamItem(course, team, kind);
        long unownedItem = teams.item(course, kind, work);
        UUID version = teams.version(course, work, submitter);
        UUID observation = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", unownedItem, version.toString(), null, Instant.now());
        UUID sealed = seal(observation);

        assertWithheld(sealed, classmate);
    }

    /** T9: a team model, which a team submits but no review reads yet, has its owner and names its submitter too. */
    @Test
    void shouldNameTheSubmitterOfATeamModel() {
        UUID modelTeam = teams.team(course, submitter);
        long model = teams.teamItem(course, modelTeam, "team.model");
        teams.version(course, model, submitter);

        assertThat(sources.isSuppressed(id(course), "team.model", model)).isFalse();
        restrict(link(submitter, false));

        assertThat(sources.isSuppressed(id(course), "team.model", model)).isTrue();
    }

    /** A board that a person captured for themselves names that person, as a team's board names its submitter. */
    @Test
    void shouldWithholdACapturedBoardAndItsReviewWhileTheirMemberIsRestricted() {
        var captured = new PrivateReviewRows(jdbc, transactions, teams)
                .review(scenario, submitter, "Return the cup", Instant.now().minusSeconds(60));
        String kind = ItemKind.CAPTURED_BOARD;
        assertThat(sources.isSuppressed(id(course), kind, captured.workId())).isFalse();

        UUID restriction = restrict(link(submitter, false));
        assertThat(sources.isSuppressed(id(course), kind, captured.workId())).isTrue();
        assertThat(authorization.permitsItem(
                        id(course), captured.itemId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();

        lift(restriction);
        assertThat(sources.isSuppressed(id(course), kind, captured.workId())).isFalse();
        assertThat(authorization.permitsItem(
                        id(course), captured.itemId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
    }

    /** T2: an ended version names its submitter as a current one does. */
    @ParameterizedTest
    @ValueSource(strings = {"WITHDRAWN", "EXPIRED"})
    void shouldWithholdTheItemWhenTheRestrictedPersonSubmittedOnlyAnEndedEarlierVersion(String state) {
        var proof = boardProof();
        jdbc.update("UPDATE team_item_version SET state = ?, title = NULL WHERE id = ?", state, proof.first());
        teams.version(course, proof.board(), classmate);
        restrict(link(submitter, false));
        link(classmate, false);

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isTrue();
        assertThat(authorization.permitsItem(id(course), proof.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
    }

    /** T3: a lifted restriction shows the results again. */
    @Test
    void shouldShowTheResultsAgainWhenTheRestrictionIsLifted() {
        var proof = boardProof();
        UUID restriction = restrict(link(submitter, false));
        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isTrue();

        lift(restriction);

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isFalse();
        assertThat(authorization.permitsItem(id(course), proof.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        assertThat(assignmentSuppressionReason(proof)).isNull();
        assertThat(ids(readResults(proof.review(), classmate)))
                .containsExactly(proof.result().toString());
        assertThat(read("/team-projects/{team}/reviews/{review}/coverage", classmate, team, proof.review())
                        .path("contentState")
                        .asString())
                .isEqualTo("SHOWN");
        var comparison = read("/reviews/{review}/compare", classmate, proof.review());
        assertThat(comparison.path("comparison").asString())
                .as(() -> "%s, from %s".formatted(comparison, comparedRows(proof)))
                .isEqualTo("FIRST_REVIEW");
        assertThat(observations
                        .read(id(course), proof.review(), classmate, null, 10)
                        .orElseThrow()
                        .observations())
                .hasSize(1);
    }

    /** T4: a version whose submitter was erased names no one, so that person's restriction does not reach it. */
    @Test
    void shouldNameNoOneForAVersionWhoseSubmitterWasErased() {
        var proof = boardProof();
        restrict(link(submitter, false));

        jdbc.update("UPDATE team_item_version SET submitted_by = NULL WHERE id = ?", proof.first());

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isFalse();
    }

    /** T5: a version in another workspace counts only for that workspace's item. */
    @Test
    void shouldNotCountAVersionThatThePersonSubmittedInAnotherWorkspace() {
        var proof = boardProof();
        var other = data.scenario().workspace();
        memberships.createMembership(other, classmate, WorkspaceRole.MEMBER);
        long elsewhere = teams.teamItem(other, teams.team(other, classmate), BOARD);
        teams.version(other, elsewhere, classmate);
        restrict(link(classmate, false));

        assertThat(sources.isSuppressed(id(other), BOARD, elsewhere)).isTrue();
        assertThat(sources.isSuppressed(id(course), BOARD, elsewhere))
                .as("another workspace's item, asked in this one")
                .isFalse();
        assertThat(sources.isSuppressed(id(course), BOARD, proof.board()))
                .as("the classmate submitted no version of this workspace's board")
                .isFalse();
    }

    /** T6: a restriction can name a link that the account disabled. */
    @Test
    void shouldCountADisabledIdentityLink() {
        var proof = boardProof();
        restrict(link(submitter, true));

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isTrue();
    }

    /**
     * T10 (ERASE-5278 condition 1): a restriction can hold an account without any identity link while its erasure
     * runs. The item names its submitter by account too, until the erasure clears the version's submitter.
     */
    @Test
    void shouldWithholdTheItemWhileTheErasureOfASubmitterWithoutAnIdentityLinkRuns() {
        var proof = boardProof();
        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isFalse();

        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", submitter);

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isTrue();
        assertThat(authorization.permitsItem(id(course), proof.item(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(assignmentSuppressionReason(proof)).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);

        jdbc.update("UPDATE team_item_version SET submitted_by = NULL WHERE id = ?", proof.first());

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board()))
                .as("the finished erasure leaves the work with the team")
                .isFalse();
    }

    /** T11 (ERASE-5278 condition 1): a submitter whose only link is an OIDC login, and that link is restricted. */
    @Test
    void shouldWithholdTheItemWhenTheOnlyIdentityLinkOfTheSubmitterIsARestrictedOidcLogin() {
        var proof = boardProof();
        long issuer = provider(IdentityProviderType.OIDC, "https://login.attribution.example.test/realms/a");
        var identity = new Identity();
        identity.setAccount(accounts.findById(submitter).orElseThrow());
        identity.setProviderId(issuer);
        identity.setProviderUserKey("oidc-" + UUID.randomUUID());
        identity.setProviderTeamId("");
        identities.saveAndFlush(identity);
        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isFalse();

        databaseTestUtils.erase(issuer, identity.getProviderUserKey(), "");

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isTrue();
        assertThat(assignmentSuppressionReason(proof)).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    /** T7: without a restriction, the team's results read normally. */
    @Test
    void shouldReadTheTeamsResultsWhenNoSubmitterIsRestricted() {
        var proof = boardProof();
        link(submitter, false);

        assertThat(sources.isSuppressed(id(course), BOARD, proof.board())).isFalse();
        assertThat(authorization.permitsItem(id(course), proof.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        long staff = account(course, WorkspaceRole.ADMIN);
        resultsRequest(proof.review(), staff).expectStatus().isNotFound().expectBody(Void.class);
        teams.join(course, team, staff, Instant.now());
        for (long reader : List.of(classmate, staff))
            assertThat(ids(readResults(proof.review(), reader)))
                    .containsExactly(proof.result().toString());
        assertThat(assignmentSuppressionReason(proof)).isNull();
    }

    private UUID restrict(PersonIdentity person) {
        return databaseTestUtils.erase(person.providerId(), person.subject(), person.providerTeamId());
    }

    private void lift(UUID restriction) {
        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);
    }

    private PersonIdentity linkSlackSubmitter() {
        long providerId = provider(IdentityProviderType.SLACK, "https://slack.com");
        String subject = "U-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)
            VALUES (?,?,?,?,now(),'MANUAL')
            """, submitter, providerId, subject, PROVIDER_TEAM_ID);
        return new PersonIdentity(providerId, subject, PROVIDER_TEAM_ID);
    }

    private Submitted submit(@Nullable Long item, String fixture, long sender, @Nullable Boolean noteShared) {
        try {
            var document = new ClassPathResource("team-review/" + fixture).getContentAsByteArray();
            return submissions.submit(
                    new Sender(id(course), team, sender),
                    CaptureRoute.PLUGIN_CAPTURE,
                    new Draft(
                            item,
                            new ItemKind(BOARD),
                            "figma-selection/1",
                            document,
                            "Cup return",
                            noteShared == null ? null : new Note("Why", noteShared),
                            null,
                            null),
                    UUID.randomUUID());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private BoardProof boardProof() {
        long board = teams.teamItem(course, team, BOARD);
        long item = teams.item(course, BOARD, board);
        UUID first = teams.version(course, board, submitter);
        UUID result = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, first.toString(), null, Instant.now());
        return new BoardProof(board, item, first, result, seal(result));
    }

    private record BoardProof(long board, long item, UUID first, UUID result, UUID review) {}

    private UUID seal(UUID observation) {
        UUID sealed = Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, observation));
        jdbc.update(
                "UPDATE review SET sealed_at = now(), completed_at = now(), status = 'COMPLETE' WHERE id = ?", sealed);
        assertThat(jdbc.update(
                        "UPDATE review_item SET result_id = ?, state = 'JUDGED' WHERE review_id = ?",
                        observation,
                        sealed))
                .isOne();
        return sealed;
    }

    /** What decides whether the review can be compared, as it is stored now. */
    private String comparedRows(BoardProof proof) {
        return Objects.requireNonNull(
                jdbc.queryForObject("""
                SELECT jsonb_build_object('review', r.status, 'reviewsOfTheItem',
                    (SELECT count(*) FROM review o WHERE o.workspace_id = r.workspace_id AND o.item_id = r.item_id),
                  'version', v.state, 'versionExpiresAt', v.expires_at, 'itemRemovedAt', t.removed_at,
                  'submitter', a.status, 'restrictionsOfTheSubmitter',
                    (SELECT count(*) FROM identity i JOIN identity_restriction x ON x.provider_id = i.provider_id
                        AND x.provider_user_key = i.provider_user_key AND x.kind = 'ERASED'
                      WHERE i.account_id = a.id))::text
                FROM review r
                JOIN team_item_version v ON v.workspace_id = r.workspace_id AND v.id = ?
                JOIN team_item t ON t.workspace_id = v.workspace_id AND t.id = v.item_id
                LEFT JOIN account a ON a.id = v.submitted_by
                WHERE r.workspace_id = ? AND r.id = ?
                """, String.class, proof.first(), id(course), proof.review()));
    }

    private JsonNode readResults(UUID reviewId, long reader) {
        return Objects.requireNonNull(resultsRequest(reviewId, reader)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec resultsRequest(UUID reviewId, long reader) {
        return client.get()
                .uri("/workspaces/{slug}/reviews/{review}/results", course.getWorkspaceSlug(), reviewId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    /** The reader learns that the review exists, and nothing of its content: no observation, count or coverage. */
    private void assertWithheld(UUID review, long reader) {
        resultsRequest(review, reader).expectStatus().isEqualTo(410);
        var coverage = read("/team-projects/{team}/reviews/{review}/coverage", reader, team, review);
        assertThat(coverage.path("contentState").asString()).isEqualTo("UNAVAILABLE");
        assertThat(coverage.path("practices").size()).isZero();
        assertThat(coverage.path("files").size()).isZero();
        assertThat(coverage.path("fileCount").isNumber()).isFalse();
        var comparison = read("/reviews/{review}/compare", reader, review);
        assertThat(comparison.path("comparison").asString()).isEqualTo("NOT_COMPARABLE");
        assertThat(comparison.path("problems").size()).isZero();
        var page = observations.read(id(course), review, reader, null, 10).orElseThrow();
        assertThat(page.evidenceAvailable()).isFalse();
        assertThat(page.observations()).isEmpty();
    }

    private JsonNode read(String route, long reader, Object... variables) {
        var uri = new ArrayList<Object>(List.of(course.getWorkspaceSlug()));
        uri.addAll(List.of(variables));
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/{slug}" + route, uri.toArray())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static List<String> ids(JsonNode page) {
        var ids = new ArrayList<String>();
        page.path("content").forEach(row -> ids.add(row.path("id").asString()));
        return ids;
    }

    /** The policy's suppression reason for the board's review assignments, or null if they pass. */
    private @Nullable ReviewJobCancellationReason assignmentSuppressionReason(BoardProof proof) {
        long practice = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM review_item WHERE review_id = ? AND item_id = ?",
                Long.class,
                proof.review(),
                proof.item()));
        var job = new ReviewJob();
        job.setWorkspaceId(id(course));
        job.setReviewId(proof.review());
        var input = new ReviewJobInput(
                proof.item(), List.of(new ReviewAssignmentId(proof.review(), practice, proof.item())));
        return policy.suppressedAssignment(job, jobAssignments.load(id(course), proof.review(), input));
    }

    /** A GitHub identity link of the account, disabled or not; returns its native key. */
    private String link(long account, boolean disabled) {
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(github());
        identity.setProviderUserKey("S" + UUID.randomUUID().toString().substring(0, 8));
        identity.setProviderTeamId("");
        if (disabled) identity.setDisabledAt(Instant.now());
        identities.saveAndFlush(identity);
        return identity.getProviderUserKey();
    }

    /** A permanent control on the native identity, as an erasure of that person leaves it. */
    private UUID restrict(String providerUserKey) {
        return databaseTestUtils.erase(github(), providerUserKey, "");
    }

    private long github() {
        return provider(IdentityProviderType.GITHUB, "https://github.com");
    }

    private long provider(IdentityProviderType type, String serverUrl) {
        return Objects.requireNonNull(
                IdentityProviderFixtures.provider(providers, type, serverUrl).getId());
    }

    private long account(Workspace workspace, WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, role);
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
