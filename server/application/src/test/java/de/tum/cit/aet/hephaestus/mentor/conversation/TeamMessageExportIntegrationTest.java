package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TeamMessageExportAdapter;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A person's own words in team discussions, in their data export (GDPR Art. 15(1)). */
class TeamMessageExportIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private TeamMessageExportAdapter export;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private RestoredMessageDeletions recovery;

    @Test
    void shouldReplayAWithdrawalWithoutErasingItsAuthor() {
        UUID mine = insert(with(with(member(1), "body", "We keep the route"), "question_closure", "The end."));
        UUID kept = insert(with(member(2), "body", "Another question"));
        long before = readyExport(author);

        assertThat(recovery.deleteAgain(place.id(), mine)).isTrue();
        assertThat(recovery.deleteAgain(place.id(), mine)).isFalse();

        assertThat(row(mine))
                .containsEntry("body", null)
                .containsEntry("question_closure", null)
                .containsEntry("author_account_id", null)
                .doesNotContainEntry("redacted_at", null);
        assertThat(row(kept)).containsEntry("body", "Another question");
        assertThat(read(before, author).getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(payload(readyExport(author), author))
                .contains("Another question")
                .doesNotContain("We keep the route", "The end.");
    }

    @Test
    void shouldHoldThePersonsOwnWordsInEveryWorkspaceAlsoAfterTheyLeft() {
        long other = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, other);
        UUID first = insert(with(member(1), "body", "We keep the route"));
        insert(with(with(member(2), "author_account_id", other), "body", "Their own words"));
        insert(composed("ANSWER", 3));
        UUID erased = insert(with(member(4), "body", "Words that went"));
        set(erased, "author_account_id = NULL, body = NULL, redacted_at = now()");
        Place elsewhere = place();
        addMembership(elsewhere, author);
        UUID theirTeam = team(elsewhere, author);
        UUID discussion = thread(elsewhere, theirTeam, teamReview(elsewhere, theirTeam));
        insert(with(
                with(
                        with(with(member(1), "workspace_id", elsewhere.id()), "team_id", theirTeam),
                        "thread_id",
                        discussion),
                "body",
                "We ask at the desk"));
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author);
        remove(theirTeam);

        assertThat(export.messages(author))
                .extracting(
                        TeamMessageExportAdapter.Message::workspace,
                        TeamMessageExportAdapter.Message::reviewId,
                        TeamMessageExportAdapter.Message::text)
                .containsExactly(
                        tuple(place.workspace().getWorkspaceSlug(), reviewOf(thread), "We keep the route"),
                        tuple(elsewhere.workspace().getWorkspaceSlug(), reviewOf(discussion), "We ask at the desk"));
        assertThat(row(first)).containsEntry("body", "We keep the route");
    }

    @Test
    void shouldPutTheWordsIntoTheExportAndExpireItWhenTheyAreErased() {
        long other = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, other);
        UUID mine = insert(with(with(member(1), "body", "We keep the route"), "question_closure", "The end."));
        insert(with(with(member(2), "author_account_id", other), "body", "Their own words"));
        long ownExport = readyExport(author);
        long otherExport = readyExport(other);
        assertThat(payload(ownExport, author))
                .contains("We keep the route", "The end.")
                .doesNotContain("Their own words");
        assertThat(payload(otherExport, other)).doesNotContain("The end.");

        set(mine, "author_account_id = NULL, body = NULL, question_closure = NULL, redacted_at = now()");

        assertThat(read(ownExport, author).getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(read(ownExport, author).getPayload()).isNull();
        assertThat(read(otherExport, other).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(payload(readyExport(author), author)).doesNotContain("We keep the route", "The end.");
        assertThat(payload(otherExport, other))
                .contains("Their own words")
                .doesNotContain("We keep the route", "The end.");
        assertThat(payload(readyExport(other), other))
                .contains("Their own words")
                .doesNotContain("We keep the route", "The end.");
    }

    @Test
    void shouldExpireTheExportsOfEveryAuthorWhenTheMessagesAreDeleted() {
        long other = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, other);
        insert(with(member(1), "body", "We keep the route"));
        insert(with(with(member(2), "author_account_id", other), "body", "Their own words"));
        long bystander = account(place, Account.Status.ACTIVE);
        long ownExport = readyExport(author);
        long otherExport = readyExport(other);
        long unrelated = readyExport(bystander);

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(read(ownExport, author).getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(read(otherExport, other).getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(read(unrelated, bystander).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    @Test
    void shouldNotPublishWordsThatAnOpenErasureRemoves() throws Exception {
        UUID mine = insert(with(with(member(1), "body", "We keep the route"), "question_closure", "The end."));
        long exportId = seedExport(author);
        var erasing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> set(mine, "author_account_id = NULL, body = NULL, question_closure = NULL, redacted_at = now()"));

        var publishing = CompletableFuture.runAsync(() -> worker.generate(exportId, author));
        erasing.commitAfter(publishing, () -> assertThat(publishing).isNotDone());
        publishing.join();

        assertThat(read(exportId, author).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(payload(exportId, author)).doesNotContain("We keep the route", "The end.");
    }

    private void addMembership(Place in, long account) {
        memberships.createMembership(in.workspace(), account, WorkspaceRole.MEMBER);
    }

    private UUID reviewOf(UUID discussion) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM team_thread WHERE id = ?", UUID.class, discussion));
    }

    private long readyExport(long accountId) {
        long exportId = seedExport(accountId);
        worker.generate(exportId, accountId);
        assertThat(read(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    private long seedExport(long accountId) {
        return Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.save(new AccountExport(accountId)).getId();
        }));
    }

    private AccountExport read(long exportId, long accountId) {
        return Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.findById(exportId).orElseThrow();
        }));
    }

    private String payload(long exportId, long accountId) {
        return new String(Objects.requireNonNull(read(exportId, accountId).getPayload()), StandardCharsets.UTF_8);
    }
}
