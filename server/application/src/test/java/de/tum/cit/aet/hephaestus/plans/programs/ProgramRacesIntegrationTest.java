package de.tum.cit.aet.hephaestus.plans.programs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.AbstractProgramIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * An admin changes a program while somebody else changes the same one. HTTP cannot hold a transaction open, so the
 * service does.
 */
class ProgramRacesIntegrationTest extends AbstractProgramIntegrationTest {
    @Autowired
    private Programs programs;

    @Autowired
    private ProgramDocuments documents;

    /** Whoever comes second sees what the first one did. */
    @Test
    void shouldTakeNoChangeForAProgramOrAMemberThatIsGoneInTheMeantime() throws Exception {
        var program = published();
        var withdrawing = HeldTransaction.holdIn(
                transactions, jdbc, () -> programs.withdraw(workspace, id(program), revision(program)));
        var whileWithdrawn = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> statusOf(change(ada, id(program), "merged", "DONE", 0))));
        withdrawing.commitAfter(whileWithdrawn);
        assertThat(whileWithdrawn.join()).isEqualTo(404);

        var again = ok(publish(get(program)));
        var without = withSteps(stepOfProgram(1));
        var draft = ok(save(again, without));
        var publishing = HeldTransaction.holdIn(
                transactions, jdbc, () -> programs.publish(workspace, id(program), revision(draft), admin));
        var whilePublished = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> statusOf(change(ada, id(program), "merged", "DONE", 0))));
        publishing.commitAfter(whilePublished);
        assertThat(whilePublished.join()).isEqualTo(404);

        var leaving =
                HeldTransaction.holdIn(transactions, jdbc, () -> workspaceMembershipService.leave(workspace, ada));
        var whileLeaving = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> statusOf(change(ada, id(program), "release", "DONE", 0))));
        leaving.commitAfter(whileLeaving);
        assertThat(whileLeaving.join()).isEqualTo(404);

        var last = get(program);
        var deleting = HeldTransaction.holdIn(
                transactions, jdbc, () -> programs.delete(workspace, id(program), revision(last)));
        var whileDeleted = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> statusOf(change(bo, id(program), "release", "DONE", 0))));
        deleting.commitAfter(whileDeleted);
        assertThat(whileDeleted.join()).isEqualTo(404);
        assertThat(owner.queryForList("SELECT account_id FROM plan_step", Long.class))
                .isEmpty();
    }

    @Test
    void shouldKeepNoNameOfAPersonWhoLeavesWhileAnAdminNamesThem() throws Exception {
        var program = create(PROGRAM);
        var leaving =
                HeldTransaction.holdIn(transactions, jdbc, () -> workspaceMembershipService.leave(workspace, ada));
        var naming = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> statusOf(audience(program, "NAMED_PEOPLE", ada))));
        leaving.commitAfter(naming);
        assertThat(naming.join()).isEqualTo(400);

        var namingBo = HeldTransaction.holdIn(
                transactions, jdbc, () -> programs.setContact(workspace, id(program), revision(program), bo));
        var boLeaves = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> workspaceMembershipService.leave(workspace, bo)));
        namingBo.commitAfter(boLeaves);
        boLeaves.join();

        assertThat(owner.queryForList("SELECT account_id FROM plan_program_person", Long.class))
                .isEmpty();
    }

    @Test
    void shouldLetOneOfTwoSavesAtTheSameTimeWin() throws Exception {
        var program = create(PROGRAM);
        var first = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> programs.saveDraft(workspace, id(program), revision(program), documents.read(OTHER), admin));

        var second = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> problem(save(program, named("Third release")), 409)));
        first.commitAfter(second);

        assertThat(second.join().get("type")).asString().endsWith("changed-since-shown");
        assertThat(get(program).path("draft")).isEqualTo(OTHER);
    }

    @Test
    void shouldNeverPublishADraftThatTheAdminDidNotSee() throws Exception {
        var program = create(PROGRAM);
        var saving = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> programs.saveDraft(workspace, id(program), revision(program), documents.read(OTHER), admin));

        var publishing =
                CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> statusOf(publish(program))));
        saving.commitAfter(publishing);

        assertThat(publishing.join()).isEqualTo(409);
        assertThat(get(program).path("status").asString()).isEqualTo("DRAFT");

        var seen = get(program);
        var publishingFirst = HeldTransaction.holdIn(
                transactions, jdbc, () -> programs.publish(workspace, id(program), revision(seen), admin));
        var savingSecond =
                CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> statusOf(save(seen, PROGRAM))));
        publishingFirst.commitAfter(savingSecond);

        assertThat(savingSecond.join()).isEqualTo(409);
        assertThat(get(program).path("draft")).isEqualTo(OTHER);
        assertThat(own(ada)).extracting(shown -> shown.path("program")).containsExactly(OTHER);
    }
}
