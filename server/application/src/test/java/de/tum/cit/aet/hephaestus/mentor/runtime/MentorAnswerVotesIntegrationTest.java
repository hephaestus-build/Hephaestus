package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPlacePersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVote;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVotes;
import de.tum.cit.aet.hephaestus.mentor.spi.VoteOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The app half of the answer vote (B41): the answer's own person sets, changes and clears one vote, through the
 * answer's own mount, while their access holds. Every other case is the one fixed refusal and writes nothing. The vote
 * goes with its answer, the workspace purge and the person's erasure. The rows that the vote rests on are written as
 * the bound owner, because their writers come later.
 */
class MentorAnswerVotesIntegrationTest extends BaseIntegrationTest {
    private static final VoteOutcome UNAVAILABLE = new VoteOutcome.Unavailable();

    @Autowired
    private AnswerVotes votes;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MentorPlacePersonDataCatalog catalog;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    @Autowired
    private AccountPurger purger;

    private long owner;
    private long workspace;

    @BeforeEach
    void setUp() {
        owner = account();
        Workspace saved = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "vote-" + UUID.randomUUID().toString().substring(0, 8)));
        workspace = Objects.requireNonNull(saved.getId());
        memberships.createMembership(saved, owner, WorkspaceRole.MEMBER);
    }

    @Test
    void shouldSetChangeAndClearTheOwnersVoteWithOneRowOnlyWhileThereIsAVote() {
        UUID answer = answer(owner, place(owner, null));

        assertThat(votes.setFromApp(answer, owner, null, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));
        assertThat(stored(answer)).containsExactly("HELPFUL");
        assertThat(votes.setFromApp(answer, owner, null, AnswerVote.NOT_HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.NOT_HELPFUL));
        String changedAt = updatedAt(answer);
        assertThat(votes.setFromApp(answer, owner, null, AnswerVote.NOT_HELPFUL))
                .as("the same vote again changes nothing")
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.NOT_HELPFUL));
        assertThat(updatedAt(answer)).as("not even the time of the last change").isEqualTo(changedAt);
        assertThat(stored(answer)).containsExactly("NOT_HELPFUL");

        assertThat(votes.clearFromApp(answer, owner, null)).isEqualTo(new VoteOutcome.Recorded(null));
        assertThat(stored(answer)).as("clearing deletes the row").isEmpty();
        assertThat(votes.clearFromApp(answer, owner, null))
                .as("a clear without a vote changes nothing")
                .isEqualTo(new VoteOutcome.Recorded(null));
    }

    @Test
    void shouldVoteOnTheWorkspaceMountsAnswerThroughThatWorkspaceOnly() {
        UUID mounted = answer(owner, place(owner, workspace));
        UUID personal = answer(owner, place(owner, null));

        assertThat(votes.setFromApp(mounted, owner, workspace, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));
        assertThat(votes.setFromApp(mounted, owner, null, AnswerVote.NOT_HELPFUL))
                .as("the personal mount does not reach a workspace's answer")
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromApp(personal, owner, workspace, AnswerVote.HELPFUL))
                .as("a workspace mount does not reach the personal answer")
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(mounted)).containsExactly("HELPFUL");
        assertThat(stored(personal)).isEmpty();
    }

    @Test
    void shouldRefuseAPersonWhoLeftTheWorkspaceAndKeepTheirStoredVote() {
        UUID mounted = answer(owner, place(owner, workspace));
        assertThat(votes.setFromApp(mounted, owner, workspace, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));

        memberships.leave(workspace, owner);

        assertThat(votes.setFromApp(mounted, owner, workspace, AnswerVote.NOT_HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.clearFromApp(mounted, owner, workspace)).isEqualTo(UNAVAILABLE);
        assertThat(stored(mounted)).as("the stored vote stays the person's").containsExactly("HELPFUL");
    }

    @Test
    void shouldRefuseEveryoneButTheAnswersOwnPerson() {
        long other = account();
        memberships.createMembership(workspaces.findById(workspace).orElseThrow(), other, WorkspaceRole.MEMBER);
        UUID personal = answer(owner, place(owner, null));
        UUID mounted = answer(owner, place(owner, workspace));

        assertThat(votes.setFromApp(personal, other, null, AnswerVote.HELPFUL)).isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromApp(mounted, other, workspace, AnswerVote.HELPFUL))
                .as("a member of the same workspace does not read another person's place")
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromApp(UUID.randomUUID(), owner, null, AnswerVote.HELPFUL))
                .as("an unknown answer gives the same result")
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(personal)).isEmpty();
        assertThat(stored(mounted)).isEmpty();
    }

    @Test
    void shouldRefuseAVoteOnAQuestionOrOnASlackAnswer() {
        UUID app = place(owner, null);
        UUID question = message(owner, app, "QUESTION", request(owner));
        UUID slackPlace = as(owner, () -> {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, created_at)
                    VALUES (?, ?, 'SLACK_DM', ?, 7, 'D1', now())
                    """, id, owner, workspace);
            return id;
        });
        UUID slackAnswer = answer(owner, slackPlace);

        assertThat(votes.setFromApp(question, owner, null, AnswerVote.HELPFUL)).isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromApp(slackAnswer, owner, workspace, AnswerVote.HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(question)).isEmpty();
        assertThat(stored(slackAnswer)).isEmpty();
    }

    @Test
    void shouldRemoveTheVoteWithItsAnswerAndThePersonAndKeepItThroughAWorkspacePurge() {
        UUID request = request(owner);
        UUID personalPlace = place(owner, null);
        UUID withRequest = message(owner, personalPlace, "ANSWER", request);
        UUID mounted = answer(owner, place(owner, workspace));
        assertThat(votes.setFromApp(withRequest, owner, null, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));
        assertThat(votes.setFromApp(mounted, owner, workspace, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));
        assertThat(stored(withRequest)).containsExactly("HELPFUL");

        as(owner, () -> jdbc.update("DELETE FROM mentor_request WHERE id = ?", request));
        assertThat(stored(withRequest)).as("the vote goes with its answer").isEmpty();

        assertThat(stored(mounted)).containsExactly("HELPFUL");
        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleteWorkspaceData(workspace));
        assertThat(stored(mounted))
                .as("the purge keeps the person's app place, its answer and its vote: the account owns the history")
                .containsExactly("HELPFUL");

        UUID kept = answer(owner, personalPlace);
        assertThat(votes.setFromApp(kept, owner, null, AnswerVote.NOT_HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.NOT_HELPFUL));
        assertThat(stored(kept)).containsExactly("NOT_HELPFUL");
        purger.purge(owner);
        assertThat(as(
                        owner,
                        () -> jdbc.queryForList(
                                "SELECT id FROM mentor_answer_vote WHERE account_id = ?", UUID.class, owner)))
                .isEmpty();
    }

    @Test
    void shouldExportTheVoteWithItsAnswerAndTheTimeOfItsLastChange() {
        UUID answer = answer(owner, place(owner, null));
        assertThat(votes.setFromApp(answer, owner, null, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));

        List<JsonNode> rows = as(owner, () -> {
            var store = catalog.contributors().stream()
                    .filter(contributor -> contributor.store().equals("mentor_answer_vote"))
                    .findFirst()
                    .orElseThrow();
            var scope = new PersonScope(owner, List.of(), List.of());
            return store.export(store.select(scope), scope);
        });

        assertThat(rows).hasSize(1);
        JsonNode row = rows.getFirst();
        assertThat(row.path("answer_id").asString()).isEqualTo(answer.toString());
        assertThat(row.path("vote").asString()).isEqualTo("HELPFUL");
        assertThat(OffsetDateTime.parse(row.path("updated_at").asString()).toInstant())
                .isEqualTo(as(
                                owner,
                                () -> Objects.requireNonNull(jdbc.queryForObject(
                                        "SELECT updated_at FROM mentor_answer_vote WHERE answer_id = ?",
                                        OffsetDateTime.class,
                                        answer)))
                        .toInstant());
    }

    private String updatedAt(UUID answer) {
        return as(
                owner,
                () -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT updated_at::text FROM mentor_answer_vote WHERE answer_id = ?", String.class, answer)));
    }

    private List<String> stored(UUID answer) {
        return as(
                owner,
                () -> jdbc.queryForList(
                        "SELECT vote FROM mentor_answer_vote WHERE answer_id = ?", String.class, answer));
    }

    private UUID place(long account, @Nullable Long mount) {
        return as(account, () -> {
            UUID id = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO mentor_place(id, account_id, kind, workspace_id, created_at) VALUES (?, ?, 'APP', ?, now())",
                    id,
                    account,
                    mount);
            return id;
        });
    }

    private UUID answer(long account, UUID place) {
        return message(account, place, "ANSWER", request(account));
    }

    private UUID message(long account, UUID place, String kind, UUID request) {
        UUID id = UUID.randomUUID();
        as(account, () -> jdbc.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, seq, text, created_at)
                VALUES (?, ?, ?, ?, ?, ?, (SELECT COALESCE(max(seq), 0) + 1 FROM mentor_message WHERE place_id = ?), 'Words', now())
                """, id, account, place, kind, id.toString(), request, place));
        return id;
    }

    /** One person's request on an app source, written through the row policy of the bound owner. */
    private UUID request(long account) {
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        as(account, () -> {
            jdbc.update("""
                    INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id, producer,
                        revision, state, transport)
                    VALUES (?, ?, 1, 'P1', ?, 'MENTOR', '1', 'LIVE', 'APP')
                    """, source, account, source.toString());
            return jdbc.update("""
                    INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                        audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                        scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref,
                        delivery_generation)
                    VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'P1', 1, 0, 0, 'PERSONAL', now(), now() + interval '1 hour',
                        '1', 'app-message:1', 0)
                    """, request, account, source);
        });
        return request;
    }

    private <T> T as(long account, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private long account() {
        return linked(AccountFixtures.withStatus("Vote owner", Account.Status.ACTIVE));
    }

    /** The person-data write fence admits an account with a linked identity only. */
    private long linked(Account account) {
        Account saved = accounts.saveAndFlush(account);
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey("vote-owner-" + saved.getId());
        // A Slack identity names its Slack workspace; the person resolver rejects one without it.
        identity.setTeamKey("T-VOTES");
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }
}
