package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class WorkflowMomentsTest {
    private static final String STEP = "b".repeat(64);
    private static final String SELECTOR = "a".repeat(64);
    private final Instant start = Instant.parse("2027-01-01T00:00:00Z");
    private final Instant due = start.plus(42, ChronoUnit.DAYS);
    private final RuntimeBinding binding = new RuntimeBinding(17, UUID.randomUUID(), "system", 1, "PERSONAL");
    private final ArrayList<AgreedMoment> rows = new ArrayList<>();
    private final AgreedMomentRepository repository = mock();
    private final Review review = mock();
    private final ReviewRun run =
            new ReviewRun(17, UUID.randomUUID(), RuntimeProtocol.object(), RuntimeProtocol.object(), null, start);

    private final ObservedItems items = mock();
    private final WorkflowMoments moments =
            new WorkflowMoments(repository, mock(), mock(), mock(), mock(), Clock.fixed(start, ZoneOffset.UTC), items);

    @BeforeEach
    void bind() {
        when(review.getRuntimePin()).thenReturn(RuntimeProtocol.object().put("work", "11"));
        when(review.getItemId()).thenReturn(11L);
        when(items.acting(17, 11)).thenReturn(Optional.of(3L));
        when(repository.findByWorkspaceIdAndWorkflowId(17, binding.run())).thenReturn(rows);
        when(repository.save(any())).thenAnswer(call -> {
            AgreedMoment row = call.getArgument(0);
            rows.add(row);
            return row;
        });
    }

    @Test
    void opensTheWorkflowInItsStoredWorkspace() {
        var authority = mock(RunAuthority.class);
        when(authority.held(eq(17L), eq(binding.run()), any())).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(17L);
            return List.of();
        });
        new WorkflowMoments(repository, mock(), mock(), authority, mock(), Clock.systemUTC(), items)
                .deliver(17, binding.run());
        verify(authority).held(eq(17L), eq(binding.run()), any());
    }

    private ObjectNode request() {
        var body = RuntimeProtocol.object();
        body.putObject("owner").put("kind", "run").put("id", binding.run().toString());
        return body;
    }

    private ObjectNode watch() {
        var request = request().put("cause", "inbox:12").put("step", STEP).put("until", due.toString());
        request.putObject("selector").put("author", "a").put("thread", "b");
        return request;
    }

    private ObjectNode reply(String id) {
        var body = request().put("id", id).put("at", start.toString());
        body.set("selector", watch().path("selector"));
        body.putObject("payload")
                .put("kind", "reply")
                .putObject("pin")
                .put("work", "11")
                .put("revision", "v1")
                .put("asOf", start.toString())
                .putObject("manifest")
                .put("id", UUID.randomUUID().toString())
                .put("digest", STEP);
        return body;
    }

    @Test
    void theFirstMatchingEventCanArriveBeforeTheWaitAndAChangedReplayIsRefused() {
        var early = reply("cause:12");
        var unrelated = reply("cause:1");
        unrelated.putObject("selector").put("author", "other").put("thread", "b");
        moments.invoke(binding, review, run, "reach", unrelated);
        assertThat(moments.invoke(binding, review, run, "reach", early)
                        .path("steps")
                        .isEmpty())
                .isTrue();
        moments.invoke(binding, review, run, "reach", reply("cause:13"));
        var result = moments.invoke(binding, review, run, "watch", watch());
        assertThat(result.at("/winner/id").asString()).isEqualTo("cause:12");
        assertThat(result.at("/winner/payload")).isEqualTo(early.path("payload"));
        assertThat(moments.invoke(binding, review, run, "watch", watch())).isEqualTo(result);
        assertThatThrownBy(() -> moments.invoke(binding, review, run, "reach", early.put("at", due.toString())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("conflict");
        assertThat(rows.getFirst().timeout(due)).isFalse();
    }

    @Test
    void sixWeeksPassInOneStepAndOnlyTheTimeoutIsRepeatedUntilReceipt() {
        moments.invoke(binding, review, run, "watch", watch());
        moments.invoke(binding, review, run, "watch", watch());
        assertThat(rows).hasSize(1);
        var row = rows.getFirst();
        assertThat(row.getCause()).isEqualTo("inbox:12");
        assertThat(row.getWorkspaceId()).isEqualTo(17);
        assertThat(row.getItemId()).isEqualTo(11L);
        assertThat(row.getConnectionId()).isEqualTo(3L);
        assertThat(row.getWorkflowId()).isEqualTo(binding.run());
        assertThat(row.timeout(due.minusMillis(1))).isFalse();
        assertThat(row.timeout(due)).isTrue();
        assertThat(row.observe("event", SELECTOR, start, due)).isFalse();
        assertThat(row.timeout(due.plusSeconds(1))).isTrue();
        row.acknowledge();
        assertThat(row.timeout(due.plusSeconds(2))).isFalse();
    }

    @Test
    void onlyTheFirstMatchingReplyOrRevisionCanClaimTheStep() {
        moments.invoke(binding, review, run, "watch", watch());
        var reply = reply("cause:" + STEP);
        for (int i = 0; i < 2; i++)
            assertThat(moments.invoke(binding, review, run, "reach", reply)
                            .path("steps")
                            .path(0)
                            .asString())
                    .isEqualTo(STEP);
        reply.put("id", "cause:" + SELECTOR).put("selector", "revision");
        ((ObjectNode) reply.required("payload")).put("kind", "revision");
        assertThat(moments.invoke(binding, review, run, "reach", reply)
                        .path("steps")
                        .isEmpty())
                .isTrue();
        assertThat(rows.getFirst().timeout(due)).isFalse();
    }

    @Test
    void changingTheDeadlineAndReportingALateReplyBothFail() {
        moments.invoke(binding, review, run, "watch", watch());
        assertThatThrownBy(() -> moments.invoke(binding, review, run, "watch", watch().put("until", start.toString())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> moments.invoke(binding, review, run, "watch", watch().put("step", "bad")))
                .isInstanceOf(IllegalArgumentException.class);
        var row = rows.getFirst();
        assertThat(row.observe("late", SELECTOR, start, due.plusSeconds(1))).isFalse();
        assertThat(row.observe("edited", "revision", start, due)).isTrue();
        assertThat(row.timeout(due)).isFalse();
    }
}
