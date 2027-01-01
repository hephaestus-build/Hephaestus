package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@NamedInterface(name = "review", propagate = false)
@RequiredArgsConstructor
public class TrialHistory {
    private final RunAuthority authority;
    private final ReviewRunRepository runs;
    private final ReviewRequestTransactions transactions;
    private final ReviewTermination termination;
    private final ReviewRuntimeQuery usage;
    private final RunHistory history;
    private final PinnedEvidence evidence;

    @NamedInterface(name = "review", propagate = false)
    public record Report(
            UUID review,
            UUID run,
            UUID caseId,
            Instant createdAt,
            String workflow,
            String version,
            String digest,
            JsonNode experiment,
            String state,
            Map<String, String> outcomes,
            Map<String, String> summaries,
            List<JsonNode> steps,
            List<String> limits,
            @Nullable BigDecimal cost) {}

    public List<UUID> recent(long ws, long account, UUID saved, String practiceVersion) {
        return transactions.readOfWorkspace(ws, () -> runs.recent(ws, account, saved, practiceVersion));
    }

    public List<Report> latest(
            long ws, long account, List<UUID> cases, String workflow, String version, long revision) {
        return runs.latest(ws, account, cases, workflow, version, Long.toString(revision)).stream()
                .map(run -> read(ws, account, run))
                .toList();
    }

    /** The newest full test of each case and practice version for these workflow versions, if this admin may read it. */
    public List<Report> newest(long ws, long account, List<UUID> cases, String workflow, List<String> versions) {
        if (cases.isEmpty() || versions.isEmpty()) return List.of();
        var found = transactions.readOfWorkspace(ws, () -> runs.newestTests(ws, cases, workflow, versions));
        var reports = new ArrayList<Report>();
        for (var run : found) {
            try {
                reports.add(read(ws, account, run));
            } catch (EntityNotFoundException hidden) {
                // A test that this admin may not open is absent for them.
            }
        }
        return reports;
    }

    /** Whether a test of this case judged this practice for this contribution. The caller checked access to the case. */
    public boolean tested(long ws, UUID saved, long practice, long person, String role) {
        return transactions.readOfWorkspace(ws, () -> runs.tested(ws, saved, practice, person, role));
    }

    public UUID run(long ws, UUID review) {
        return transactions.readOfWorkspace(
                ws,
                () -> runs.findByWorkspaceIdAndReviewId(ws, review).stream()
                        .findFirst()
                        .orElseThrow(TrialHistory::unknown)
                        .getRunId());
    }

    private static EntityNotFoundException unknown() {
        return new EntityNotFoundException("We could not open this trial.");
    }

    /**
     * A person asks here, so a run that the authority refuses is absent for them, like one that nobody has. While the
     * authority is busy, its own exception stays.
     */
    private <T> T held(long ws, UUID run, Function<RunAuthority.Locked, T> action) {
        try {
            return authority.held(ws, run, action);
        } catch (IllegalArgumentException refused) {
            var absent = unknown();
            absent.initCause(refused);
            throw absent;
        }
    }

    private UUID check(RunAuthority.Locked locked, long account) {
        var r = locked.review();
        var id = r.getSavedCaseId();
        var pin = r.getRuntimePin();
        if (id == null
                || pin == null
                || !r.isSavedTrial()
                || !Objects.equals(r.getRequestedById(), account)
                || !r.getChecks().at("/experiment/practiceVersion").isString()
                || !evidence.permits(locked.access(), r.getId(), locked.run().getRunId(), pin)) throw unknown();
        return id;
    }

    public Report read(long ws, long account, UUID run) {
        return held(ws, run, locked -> {
            var id = check(locked, account);
            var review = locked.review();
            var version = locked.run().getVersion();
            var events = runs.events(ws, run);
            var steps = events.stream()
                    .map(RunEvent::getEvent)
                    .filter(e -> e.has("progress"))
                    .map(e -> e.path("progress"))
                    .toList();
            var limits = new ArrayList<String>();
            var outcomes = new TreeMap<String, String>();
            var summaries = new TreeMap<String, String>();
            if (review.getStatus() != ReviewStatus.COMPLETE
                    || review.getReport() == null
                    || events.isEmpty()
                    || !"finished"
                            .equals(events.getLast().getEvent().path("state").asString(""))) limits.add("INCOMPLETE");
            if (steps.stream().anyMatch(s -> "failed".equals(s.path("state").asString("")))) limits.add("FAILED_STEP");
            for (var target : locked.targets()) {
                var closure = target.getClosure();
                var key = target.getPracticeVersionId() + "/" + target.getRole() + "/" + target.getPerson();
                if (closure == null || !closure.at("/judgment/outcome").isString() || review.getReport() == null) {
                    limits.add("MISSING_CHECK");
                    continue;
                }
                if (closure.path("coverage")
                        .valueStream()
                        .anyMatch(c -> !c.path("omitted").isEmpty()
                                || c.path("receipts")
                                        .valueStream()
                                        .anyMatch(r -> !"complete"
                                                .equals(r.path("status").asString("")))))
                    limits.add("OMITTED_EVIDENCE");
                summaries.put(key, closure.at("/judgment/summary").asString(""));
                outcomes.put(key, closure.at("/judgment/outcome").asString());
            }
            var cost = usage.usage(ws, review.getId());
            return new Report(
                    review.getId(),
                    run,
                    id,
                    review.getCreatedAt(),
                    version.required("workflow").asString(),
                    version.required("id").asString(),
                    version.required("digest").asString(),
                    review.getChecks().path("experiment"),
                    review.getStatus().name(),
                    outcomes,
                    summaries,
                    steps,
                    limits.stream().distinct().toList(),
                    cost.priced() && cost.calls() > 0 && !cost.includesUpperBound() ? cost.costUsd() : null);
        });
    }

    public void requireScope(long ws, long account, UUID run, String workflow, UUID saved) {
        held(ws, run, locked -> {
            if (!saved.equals(check(locked, account))
                    || !workflow.equals(
                            locked.run().getVersion().path("workflow").asString(""))) throw unknown();
            return true;
        });
    }

    public void stopConversation(long ws, long account, UUID conversation) {
        var active =
                transactions.readOfWorkspace(ws, () -> runs.conversationRuns(ws, account, conversation.toString()));
        for (var run : active) cancel(ws, account, run, conversation);
    }

    public boolean cancel(long ws, long account, UUID run, UUID conversation) {
        return held(ws, run, locked -> {
            check(locked, account);
            if (!conversation
                    .toString()
                    .equals(locked.review()
                            .getChecks()
                            .at("/experiment/conversationId")
                            .asString(""))) throw unknown();
            return termination.cancel(ws, locked.review().getId());
        });
    }

    /** @param act the request of the person who reads the step. A workflow conversation has none. */
    public String detail(long ws, long account, @Nullable PersonAct act, UUID run, JsonNode ref) {
        var id = ref.required("id").asString();
        held(ws, run, locked -> {
            check(locked, account);
            var event = runs.step(ws, run, id).orElseThrow(TrialHistory::unknown);
            if (!ref.equals(event.getEvent().at("/progress/detail"))) throw unknown();
            return locked.binding();
        });
        var result = act == null
                ? history.stepForRun(new RunHistory.Reader(ws, account, null, null, () -> true), run, id)
                : history.step(RunHistory.Reader.of(ws, act, null, () -> true), run, id);
        var value = result.value();
        if (value == null) throw unknown();
        held(ws, run, locked -> check(locked, account));
        return value;
    }
}
