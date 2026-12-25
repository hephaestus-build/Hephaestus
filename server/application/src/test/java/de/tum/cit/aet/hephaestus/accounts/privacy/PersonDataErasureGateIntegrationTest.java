package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataReplyDeletions.Evidence;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataReplyDeletions.Gate;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord.Outcome;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What an erasure's two gates decide from the rows of its request alone: the step of the frozen Slack replies in a
 * recovery run, during which no outbox runs, and the step of a store that removes copies itself. Whole erasures pass
 * the first gate in {@link UnconfirmedConversationCopyErasureIntegrationTest} and the second one in {@link
 * MentorRetractWaitIntegrationTest}. {@link PersonDataRecoveryIntegrationTest} has whole recoveries.
 */
class PersonDataErasureGateIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private PersonDataReplyDeletions replies;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private long workspace;
    private UUID request;

    @BeforeEach
    void previewAnErasure() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        var person = persistUser("reply-gate-" + suffix);
        workspace = Objects.requireNonNull(
                createWorkspace("reply-gate-" + suffix, "Gate", "reply-gate-" + suffix, AccountType.ORG, person)
                        .getId());
        long administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        request = Objects.requireNonNull(TestErasure.of(beans)
                .only(SlackReplyDeletion.STORE)
                .build()
                .preview(administrator, accountId(person), List.of())
                .request()
                .getId());
    }

    /** #5979: the original timeline passed the gate, and its fact names the reply. The restored row has no outcome. */
    @Test
    void shouldPassForAReplyThatASettledFactNames() {
        String reply = reply();
        assertThat(gate(null, reply)).isEqualTo(Gate.WAITING);

        assertThat(gate(new Evidence(true, Set.of(PersonDataReplyDeletions.digest(workspace, reply))), reply))
                .isEqualTo(Gate.READY);
    }

    /**
     * #5979: a settled fact names a reply by the digest of its workspace and locator. The same locator in another
     * workspace is another reply, so a fact that names it settles nothing here.
     */
    @Test
    void shouldNotSettleAReplyWithTheDigestOfTheSameLocatorInAnotherWorkspace() {
        String reply = reply();
        gate(null, reply);

        assertThat(gate(new Evidence(true, Set.of(PersonDataReplyDeletions.digest(workspace + 1, reply))), reply))
                .isEqualTo(Gate.NEEDS_ADMINISTRATOR);

        assertThat(resolved(reply)).isFalse();
    }

    /** #5447 C1 row 14 and #5979 R4: with no evidence, a recovery run stops for the frozen reply and enqueues nothing. */
    @Test
    void shouldStopForAReplyWithoutEvidenceAndEnqueueNoDelete() {
        String reply = reply();

        assertThat(gate(new Evidence(false, Set.of()), reply)).isEqualTo(Gate.NEEDS_ADMINISTRATOR);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE lane_key LIKE ?",
                        Long.class,
                        "slack-reply-delete:" + request + ":%"))
                .isZero();
    }

    /**
     * #5979 R5, R6 and R8: the restored database shows one delete that failed and one reply with no outcome. A replayed
     * resolution covers the failed one, because only a Resume after the recovery point can have recorded it. It does not
     * cover the other, so the request stops either way, and without a resolution both stay unresolved.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldResolveOnlyTheFailedDeleteWithAReplayedResolution(boolean resolution) {
        String failed = reply();
        String pending = reply();
        gate(null, failed, pending);
        replies.settle(idOf(failed), Outcome.NOT_DELETABLE, "token_revoked");

        assertThat(gate(new Evidence(resolution, Set.of()), failed, pending)).isEqualTo(Gate.NEEDS_ADMINISTRATOR);

        assertThat(resolved(failed)).isEqualTo(resolution);
        assertThat(resolved(pending)).isFalse();
    }

    /** #5979 R7: a reply that the restored database shows as deleted needs no evidence. */
    @Test
    void shouldPassForAReplyThatTheRestoredDatabaseShowsDeleted() {
        String reply = reply();
        gate(null, reply);
        replies.settle(idOf(reply), Outcome.DELETED, null);

        assertThat(gate(new Evidence(false, Set.of()), reply)).isEqualTo(Gate.READY);
    }

    @ParameterizedTest
    @EnumSource
    void shouldPassOnlyForACopyThatItsRemovalFoundGone(ExternalRemoval.State state) {
        var expected = state == ExternalRemoval.State.PENDING
                ? Gate.WAITING
                : state.removed() ? Gate.READY : Gate.NEEDS_ADMINISTRATOR;

        assertThat(removalGate(null, removal(Instant.now(), state))).isEqualTo(expected);
    }

    /** One copy is removed and one removal still runs: the step waits, so the store erases neither. */
    @Test
    void shouldWaitForEveryRemoval() {
        assertThat(removalGate(
                        null,
                        removal(Instant.now(), ExternalRemoval.State.DELETED),
                        removal(Instant.now(), ExternalRemoval.State.PENDING)))
                .isEqualTo(Gate.WAITING);
    }

    /** The bound listed the copy, and its removal then fails: the late outcome replaces the bound's, still listed. */
    @Test
    void shouldKeepListingACopyWhoseRemovalFailsAfterTheBound() {
        var overdue = removal(
                Instant.now().minus(PersonDataReplyDeletions.LIMIT).minusSeconds(60), ExternalRemoval.State.PENDING);
        assertThat(removalGate(null, overdue)).isEqualTo(Gate.NEEDS_ADMINISTRATOR);
        assertThat(recorded(overdue))
                .containsEntry("outcome", "NOT_CONFIRMED_GONE")
                .containsEntry("last_code", PersonDataExternalRemovals.WAIT_BOUND);

        var refused = new ExternalRemoval(
                overdue.removalId(),
                workspace,
                overdue.locator(),
                null,
                overdue.enqueuedAt(),
                ExternalRemoval.State.NOT_DELETABLE);
        assertThat(replies.listedRemovals(request, Map.of(refused.removalId(), refused)))
                .as("the page before the next pass records the late outcome")
                .containsExactly(new ListedCopy(workspace, refused.locator(), CopyHandler.DELETE_FAILED));

        assertThat(removalGate(null, refused)).isEqualTo(Gate.NEEDS_ADMINISTRATOR);
        assertThat(recorded(refused)).containsEntry("outcome", "NOT_DELETABLE").containsEntry("resolved_at", null);
        assertThat(replies.listedRemovals(request, Map.of(refused.removalId(), refused)))
                .containsExactly(new ListedCopy(workspace, refused.locator(), CopyHandler.DELETE_FAILED));
    }

    /**
     * B4: the administrator's replayed resolution covered the copies shown then, so it never resolves a copy that a
     * store removes itself. Only a replayed fact that names the copy does.
     */
    @Test
    void shouldResolveARemovalInARecoveryOnlyByAFactThatNamesIt() {
        var open = removal(Instant.now(), ExternalRemoval.State.PENDING);

        assertThat(removalGate(new Evidence(true, Set.of()), open)).isEqualTo(Gate.NEEDS_ADMINISTRATOR);
        assertThat(recorded(open)).containsEntry("resolved_at", null).containsEntry("outcome", null);

        var named = Set.of(PersonDataExternalRemovals.digest(workspace, open.removalId()));
        assertThat(removalGate(new Evidence(false, named), open)).isEqualTo(Gate.READY);
    }

    private ExternalRemoval removal(Instant enqueuedAt, ExternalRemoval.State state) {
        return new ExternalRemoval(
                UUID.randomUUID(), workspace, "slack:T0GATE/D0GATE/1700000000.000200", null, enqueuedAt, state);
    }

    private Gate removalGate(@Nullable Evidence recovery, ExternalRemoval... removals) {
        return Objects.requireNonNull(transactions.execute(
                status -> replies.removalGate(request, "mentor_effect", List.of(removals), recovery)));
    }

    private Map<String, @Nullable Object> recorded(ExternalRemoval removal) {
        return jdbc.queryForMap(
                "SELECT * FROM person_data_external_removal WHERE request_id = ? AND removal_id = ?",
                request,
                removal.removalId());
    }

    /** One pass through the step with these frozen replies. Without evidence it is a pass of the running server. */
    private Gate gate(@Nullable Evidence recovery, String... locators) {
        var frozen = new PersonDataSelection(Arrays.stream(locators)
                .map(locator -> new RowKey(Map.of("workspace_id", Long.toString(workspace), "locator", locator)))
                .toList());
        return Objects.requireNonNull(transactions.execute(status -> replies.gate(request, frozen, recovery)));
    }

    private static String reply() {
        return "slack:T0GATE/D0GATE/1700000000.000100?question=" + UUID.randomUUID();
    }

    private UUID idOf(String locator) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM person_data_reply_deletion WHERE request_id = ? AND locator = ?",
                UUID.class,
                request,
                locator));
    }

    private boolean resolved(String locator) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT resolved_at IS NOT NULL FROM person_data_reply_deletion WHERE request_id = ? AND locator = ?",
                Boolean.class,
                request,
                locator));
    }
}
