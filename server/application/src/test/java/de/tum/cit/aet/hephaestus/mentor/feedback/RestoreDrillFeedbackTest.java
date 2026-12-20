package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreTreatment;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

class RestoreDrillFeedbackTest extends AbstractFeedbackRestoreIntegrationTest {
    private static final Set<String> PASSED = new HashSet<>();
    private static final List<String> CASES = List.of("70", "85");

    @Test
    void shouldRecordTheFoundPartAndSendOnlyTheRemainingPartAfterLift() {
        String target = "github:42#8";
        keepCopiesWithoutTheirOriginalSend(target, true);
        var id = enqueueAtBarrier(target, "own", false);
        markHistory(target, List.of(marker(target, "own", 1, "summary")));

        settle(id, () -> {}).run();

        assertThat(action(id)).containsEntry("restore_outcome", "ABSENT");
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.PLANNED);
        assertThat(children().getFirst().getExternalRef()).isEqualTo("ref-own-summary");
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        context.getBean(RestoreCheckStore.class).lift();
        assertThat(context.getBean(RestoreBarrier.class).isUp()).isFalse();
        due();
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isOne();
        PASSED.add("70");
    }

    @Test
    void shouldFindAReplyByItsKeyAndLeaveRetractToRepeat() {
        String target = "gitlab:42!8";
        keepCopiesWithoutTheirOriginalSend(target, false);
        barrier(true);
        String reply = "reply:v1:reply";
        var id = enqueue(target, 1, reply);
        markHistory(
                target,
                List.of(new DeliveryMarkers.Marker(
                        reply, "reply-ref", null, null, null, "reply", null, List.of(), false)));

        settle(id, () -> {}).run();

        assertThat(action(id)).containsEntry("restore_outcome", "FOUND").containsEntry("readback_ref", "reply-ref");
        assertThat(ActionKind.RETRACT_FEEDBACK.restoreTreatment()).isEqualTo(RestoreTreatment.REPEAT);
        PASSED.add("85");
    }

    @AfterAll
    static void report() throws IOException {
        var output = Path.of("build", "restore-drill-feedback", "summary.txt");
        Files.createDirectories(output.getParent());
        String failed = CASES.stream().filter(id -> !PASSED.contains(id)).collect(Collectors.joining(" "));
        Files.writeString(
                output, (failed.isEmpty() ? "PASS " + PASSED.size() + "/" + CASES.size() : "FAIL " + failed) + "\n");
    }
}
