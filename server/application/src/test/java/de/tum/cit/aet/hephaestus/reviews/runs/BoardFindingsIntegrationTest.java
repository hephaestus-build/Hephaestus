package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings.Found;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** What the feedback on a board reads of its Reviews, and what it may still rest on when it is written. */
@OwnerScope.StoredOwnerOperation
class BoardFindingsIntegrationTest extends BaseIntegrationTest {
    private static final String WORDS = "Nobody returns the cups";

    @Autowired
    private BoardFindings findings;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    private ReviewIntegrationData.Scenario scenario;
    private long workspace;
    private long sender;
    private BoardStorageData.BoardReview board;
    private UUID said;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        sender = Objects.requireNonNull(scenario.account().getId());
        board = boards.review(scenario, sender, WORDS, Instant.now().minusSeconds(3600));
        said = BoardAnswerRows.findingVersionOf(board.reviewId());
    }

    @Test
    void shouldGiveWhatTheReviewFoundWithItsQuotesAndVersion() {
        assertThat(ofReview(board.reviewId()))
                .containsExactly(new Found(said, board.versionId(), false, "MAJOR", WORDS, WORDS, List.of(WORDS)));
        assertThat(inWorkspace(() -> findings.hold(workspace, Set.of(said)))).isTrue();
    }

    @Test
    void shouldGiveTheWordsOfThePersonWhoCorrectedAFindingAndHoldOnlyThose() {
        UUID corrected = laterVersion(2, "ACTIVE", "One cup stays");

        assertThat(ofReview(board.reviewId())).extracting(Found::versionId).containsExactly(corrected);
        assertThat(ofReview(board.reviewId())).extracting(Found::statement).containsExactly("One cup stays");
        assertThat(inWorkspace(() -> findings.hold(workspace, Set.of(said)))).isFalse();
        assertThat(inWorkspace(() -> findings.hold(workspace, Set.of(corrected))))
                .isTrue();

        laterVersion(3, "WITHDRAWN", "One cup stays");

        assertThat(ofReview(board.reviewId())).isEmpty();
        assertThat(inWorkspace(() -> findings.hold(workspace, Set.of(corrected))))
                .isFalse();
    }

    @Test
    void shouldGiveNothingOfAVersionThatEnded() {
        boards.expire(board.versionId());

        assertThat(ofReview(board.reviewId())).isEmpty();
    }

    @Test
    void shouldGiveNothingWhileThePersonWhoSentTheBoardIsRestricted() {
        UUID restriction = restrictSender();

        assertThat(ofReview(board.reviewId())).isEmpty();
        assertThat(inWorkspace(() -> findings.hold(workspace, Set.of(said)))).isFalse();

        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM identity_restriction WHERE id=?", restriction);

        assertThat(ofReview(board.reviewId())).extracting(Found::versionId).containsExactly(said);
    }

    @Test
    void shouldNameTheReviewOfTheBoardBeforeThisOne() {
        UUID version = boards.version(scenario.workspace(), board.boardId(), sender, "The second board");
        UUID second = boards.check(scenario, sender, board.itemId(), version, "The second board", Instant.now())
                .getReviewId();
        boards.review(data.onOtherWork(scenario), sender, "Another board", Instant.now());

        assertThat(inWorkspace(() -> findings.previous(workspace, board.itemId(), second)))
                .contains(board.reviewId());
        assertThat(inWorkspace(() -> findings.previous(workspace, board.itemId(), board.reviewId())))
                .isEmpty();
    }

    @Test
    void shouldHoldNothingOfAnotherWorkspaceOrWithoutTheTransactionThatWrites() {
        long elsewhere = Objects.requireNonNull(
                data.inAnotherWorkspace(scenario).workspace().getId());

        assertThat(transactions.<Boolean>execute(status -> {
                    owners.ofWorkspaceJob(elsewhere);
                    return findings.hold(elsewhere, Set.of(said));
                }))
                .isFalse();
        assertThatThrownBy(() -> findings.hold(workspace, Set.of(said)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private List<Found> ofReview(UUID review) {
        return inWorkspace(() -> findings.ofReview(workspace, board.itemId(), review));
    }

    private <T> T inWorkspace(Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return read.get();
        }));
    }

    /** Restricts the sender's GitHub identity, as an erasure request does. */
    private UUID restrictSender() {
        long provider = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setServerId(provider);
        identity.setProviderUserKey("S" + UUID.randomUUID().toString().substring(0, 8));
        identity.setProviderTeamId("");
        identities.save(identity);
        return databaseTestUtils.erase(provider, identity.getProviderUserKey(), "");
    }

    /** What a person made of the Finding, with a copy of its evidence unless they withdrew it. */
    private UUID laterVersion(int number, String state, String statement) {
        UUID id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc().update("""
                WITH later AS (
                    INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,
                        statement,severity,explanation)
                    SELECT ?,workspace_id,finding_id,kind,?,item_version,?,?,severity,explanation
                    FROM reviews.finding_version WHERE id=? RETURNING id,state
                )
                INSERT INTO reviews.evidence(id,workspace_id,finding_version_id,ordinal,kind,is_subject,item_id,version,
                    part_type,part_key,quote,quoted)
                SELECT gen_random_uuid(),e.workspace_id,l.id,e.ordinal,e.kind,e.is_subject,e.item_id,e.version,
                    e.part_type,e.part_key,e.quote,e.quoted
                FROM reviews.evidence e CROSS JOIN later l WHERE e.finding_version_id=? AND l.state='ACTIVE'
                """, id, number, state, statement, said, said);
        return id;
    }
}
