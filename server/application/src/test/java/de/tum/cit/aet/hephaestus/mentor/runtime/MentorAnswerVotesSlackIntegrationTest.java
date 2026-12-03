package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVote;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVotes;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.mentor.spi.VoteOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Slack half of the answer vote (B41): the button's signed voter, binding and audience. The Slack binding guard
 * (A9b) is stubbed to capture the linked account, so the test proves the vote's own checks: the answer's person, its
 * delivered post, and its place. The test builds the port around the stub, so the application context stays the shared
 * one, and runs each call in its own transaction as the bean does.
 */
class MentorAnswerVotesSlackIntegrationTest extends BaseIntegrationTest {
    private static final VoteOutcome UNAVAILABLE = new VoteOutcome.Unavailable();
    private static final String POSTED = "1700000000.000200";

    private final MentorAuthorization authorization = mock(MentorAuthorization.class);

    @Autowired
    private MentorAnswerVoteRepository voteRows;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private AccountRepository accounts;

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

    private long owner;
    private long workspace;
    private Binding binding;
    private VerifiedActor voter;

    private AnswerVotes votes;

    @BeforeEach
    void setUp() {
        votes = new InTransaction(new MentorAnswerVotes(voteRows, authorization, fence, owners));
        owner = account();
        workspace = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        binding = new Binding(workspace, 7, "T1");
        voter = new VerifiedActor("U1", owner);
        captures(owner);
    }

    @Test
    void shouldSetAndClearTheVoteOnADeliveredAnswerInItsDm() {
        UUID answer = deliveredAnswer(place(owner, null));

        assertThat(votes.setFromSlack(answer, voter, binding, dm(null), AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));
        assertThat(votes.setFromSlack(answer, voter, binding, dm(POSTED), AnswerVote.NOT_HELPFUL))
                .as("a top-level post that got replies reports its own ts as the thread root")
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.NOT_HELPFUL));
        assertThat(stored(answer)).containsExactly("NOT_HELPFUL");
        assertThat(votes.clearFromSlack(answer, voter, binding, dm(null))).isEqualTo(new VoteOutcome.Recorded(null));
        assertThat(stored(answer)).isEmpty();
    }

    @Test
    void shouldVoteInADmThreadOnlyThroughThatThread() {
        String root = "1700000000.000100";
        UUID answer = deliveredAnswer(place(owner, root));

        assertThat(votes.setFromSlack(answer, voter, binding, dm(root), AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));
        assertThat(votes.setFromSlack(answer, voter, binding, dm(null), AnswerVote.NOT_HELPFUL))
                .as("the top level is another place")
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromSlack(answer, voter, binding, dm("1700000000.000900"), AnswerVote.NOT_HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(answer)).containsExactly("HELPFUL");
    }

    @Test
    void shouldRefuseAnAnswerWhosePostIsNotDelivered() {
        UUID pending = answer(place(owner, null), null);
        UUID unconfirmed = answer(place(owner, "1700000000.000300"), "UNCONFIRMED");

        assertThat(votes.setFromSlack(pending, voter, binding, dm(null), AnswerVote.HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromSlack(unconfirmed, voter, binding, dm("1700000000.000300"), AnswerVote.HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(pending)).isEmpty();
        assertThat(stored(unconfirmed)).isEmpty();
    }

    @Test
    void shouldRefuseAnotherChannelBindingOrWorkspace() {
        UUID answer = deliveredAnswer(place(owner, null));

        assertThat(votes.setFromSlack(
                        answer, voter, binding, new Audience(Transport.SLACK, 7L, "D2", null), AnswerVote.HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromSlack(
                        answer,
                        voter,
                        new Binding(workspace, 8, "T1"),
                        new Audience(Transport.SLACK, 8L, "D1", null),
                        AnswerVote.HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(votes.setFromSlack(answer, voter, new Binding(workspace - 1, 7, "T1"), dm(null), AnswerVote.HELPFUL))
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(answer)).isEmpty();
    }

    @Test
    void shouldRefuseAVoterWhoIsNotTheAnswersLinkedPerson() {
        UUID answer = deliveredAnswer(place(owner, null));
        long other = account();

        assertThat(votes.setFromSlack(answer, new VerifiedActor("U1", null), binding, dm(null), AnswerVote.HELPFUL))
                .as("an unlinked actor")
                .isEqualTo(UNAVAILABLE);
        captures(other);
        assertThat(votes.setFromSlack(answer, new VerifiedActor("U2", other), binding, dm(null), AnswerVote.HELPFUL))
                .as("another linked account reads no answer of the owner")
                .isEqualTo(UNAVAILABLE);
        when(authorization.captureSlack(any(), any(), any())).thenReturn(new MentorAuthorization.Capture.Refused());
        assertThat(votes.setFromSlack(answer, voter, binding, dm(null), AnswerVote.HELPFUL))
                .as("the binding guard refused")
                .isEqualTo(UNAVAILABLE);
        captures(other);
        assertThat(votes.setFromSlack(answer, voter, binding, dm(null), AnswerVote.HELPFUL))
                .as("a stamp of another account")
                .isEqualTo(UNAVAILABLE);
        assertThat(stored(answer)).isEmpty();
    }

    @Test
    void shouldChangeNothingAndAnswerBusyWhileAWriterHoldsAnAuthorityGuard() {
        UUID answer = deliveredAnswer(place(owner, null));
        assertThat(votes.setFromSlack(answer, voter, binding, dm(null), AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Recorded(AnswerVote.HELPFUL));

        when(authorization.captureSlack(any(), any(), any())).thenReturn(new MentorAuthorization.Capture.Busy());

        assertThat(votes.setFromSlack(answer, voter, binding, dm(null), AnswerVote.NOT_HELPFUL))
                .as("a busy guard is no refusal")
                .isEqualTo(new VoteOutcome.Busy());
        assertThat(votes.clearFromSlack(answer, voter, binding, dm(null))).isEqualTo(new VoteOutcome.Busy());
        assertThat(stored(answer)).containsExactly("HELPFUL");
    }

    private void captures(long account) {
        when(authorization.captureSlack(any(), any(), any()))
                .thenReturn(new MentorAuthorization.Capture.Stamped(new ScopeStamp(
                        account,
                        1,
                        ScopeStamp.NO_READER_POLICY,
                        ScopeStamp.NO_GRANT,
                        new AuthorityScope.Slack(workspace, 7, 1, "U1"))));
    }

    private static Audience dm(@Nullable String threadRoot) {
        return new Audience(Transport.SLACK, 7L, "D1", threadRoot);
    }

    private List<String> stored(UUID answer) {
        return as(() ->
                jdbc.queryForList("SELECT vote FROM mentor_answer_vote WHERE answer_id = ?", String.class, answer));
    }

    private UUID place(long account, @Nullable String threadRoot) {
        return as(() -> {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, thread_root,
                        created_at)
                    VALUES (?, ?, ?, ?, 7, 'D1', ?, now())
                    """, id, account, threadRoot == null ? "SLACK_DM" : "SLACK_DM_THREAD", workspace, threadRoot);
            return id;
        });
    }

    private UUID deliveredAnswer(UUID place) {
        return answer(place, "DELIVERED");
    }

    /** An answer in the place, with its request's answer effect settled as {@code outcome}, or none. */
    private UUID answer(UUID place, @Nullable String outcome) {
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID answer = UUID.randomUUID();
        as(() -> {
            jdbc.update("""
                    INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                        producer, revision, state)
                    VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE')
                    """, source, owner, workspace, source.toString());
            jdbc.update("""
                    INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                        audience_connection_id, audience_container_id, scope_account_generation, scope_reader_epoch,
                        scope_consent_epoch, scope_authority, opened_at, deadline, admitted_revision,
                        admitted_source_ref, delivery_generation)
                    VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 7, 'D1', 1, 0, 0, 'PERSONAL', now(), now() + interval '1 hour',
                        '1.1', 'provider-event:1', 0)
                    """, request, owner, source);
            jdbc.update("""
                    INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, seq, text,
                        created_at)
                    VALUES (?, ?, ?, 'ANSWER', ?, ?, (SELECT COALESCE(max(seq), 0) + 1 FROM mentor_message WHERE place_id = ?), 'Words', now())
                    """, answer, owner, place, answer.toString(), request, place);
            if (outcome == null) return 0;
            return jdbc.update(
                    """
                    INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, request_id, request_version,
                        effect_key, kind, audience_transport, audience_container_id, transport, route_team_id,
                        route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                        route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                        scope_consent_epoch, scope_authority, deadline, marker, delivery_generation, outcome,
                        outcome_provider_ref, settled_at, created_at)
                    VALUES (gen_random_uuid(), ?, 'PERSONAL', ?, ?, 1, ?, 'ANSWER', 'SLACK', 'D1', 'SLACK', 'T1', 'D1',
                        '1700000000.000100', 7, ?, 'U1', ?, 1, 0, 0, 'SLACK', now() + interval '1 hour', ?, 0, ?, ?,
                        now(), now())
                    """,
                    owner,
                    workspace,
                    request,
                    "request:" + request + ":terminal",
                    owner,
                    "f".repeat(64),
                    "m".repeat(64),
                    outcome,
                    outcome.equals("DELIVERED") ? POSTED : null);
        });
        return answer;
    }

    private <T> T as(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(owner);
            return work.get();
        }));
    }

    private long account() {
        return linked(new Account("Slack voter"));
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
        identity.setProviderUserKey("slack-voter-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }

    /** Runs each call of the port in its own transaction, as the bean's {@code @Transactional} does. */
    private final class InTransaction implements AnswerVotes {
        private final AnswerVotes port;

        private InTransaction(AnswerVotes port) {
            this.port = port;
        }

        @Override
        public VoteOutcome setFromSlack(
                UUID answerId, VerifiedActor voter, Binding binding, Audience audience, AnswerVote vote) {
            return inTransaction(() -> port.setFromSlack(answerId, voter, binding, audience, vote));
        }

        @Override
        public VoteOutcome clearFromSlack(UUID answerId, VerifiedActor voter, Binding binding, Audience audience) {
            return inTransaction(() -> port.clearFromSlack(answerId, voter, binding, audience));
        }

        @Override
        public VoteOutcome setFromApp(UUID answerId, long verifiedAccountId, @Nullable Long mount, AnswerVote vote) {
            return inTransaction(() -> port.setFromApp(answerId, verifiedAccountId, mount, vote));
        }

        @Override
        public VoteOutcome clearFromApp(UUID answerId, long verifiedAccountId, @Nullable Long mount) {
            return inTransaction(() -> port.clearFromApp(answerId, verifiedAccountId, mount));
        }

        private VoteOutcome inTransaction(Supplier<VoteOutcome> call) {
            return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> call.get()));
        }
    }
}
