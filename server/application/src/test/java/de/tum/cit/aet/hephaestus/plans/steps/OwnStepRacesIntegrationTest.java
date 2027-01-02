package de.tum.cit.aet.hephaestus.plans.steps;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.AbstractProgramIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A person changes a step while an erasure or an admin acts on the same rows. HTTP cannot hold a transaction open, so
 * the service does.
 */
class OwnStepRacesIntegrationTest extends AbstractProgramIntegrationTest {
    @Autowired
    private OwnPrograms ownPrograms;

    @Autowired
    private PersonDataService personData;

    @Test
    void shouldKeepNoChangeOfAPersonWhomAnErasureTakesInTheMeantime() throws Exception {
        var program = published();
        var changing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ownPrograms.setStep(workspace, id(program), "merged", ada, OwnStepStatus.DONE, false, 0));

        var erasing = CompletableFuture.runAsync(OrganizationJobs.capture(() -> personData.eraseForAccount(ada)));
        changing.commitAfter(erasing);
        erasing.join();

        assertThat(ownRows(ada)).isEmpty();
    }

    @Test
    void shouldLetAnAdminActOnlyAfterAChangeThatCameFirstAndLeaveOneRowForTwoAtOnce() throws Exception {
        var program = published();
        var first = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ownPrograms.setStep(workspace, id(program), "merged", ada, OwnStepStatus.DONE, false, 0));
        var second = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> statusOf(change(ada, id(program), "merged", "OPEN", true, 0))));
        first.commitAfter(second);
        assertThat(second.join()).isEqualTo(200);
        assertThat(ownRows(ada)).hasSize(1);
        assertThat(ownSteps(ada).getFirst().path("leftOut").booleanValue()).isTrue();

        var changing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ownPrograms.setStep(workspace, id(program), "release", ada, OwnStepStatus.DONE, false, 0));
        var deleting = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> statusOf(delete(program))));
        changing.commitAfter(deleting);

        assertThat(deleting.join()).isEqualTo(204);
        assertThat(ownRows(ada)).as("the changes go with the program").isEmpty();
    }
}
