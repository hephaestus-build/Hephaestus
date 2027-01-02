package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.evaluation.cases.Expectations;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TestReportDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningEntries.Version;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowDrafts;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Test cases of the workspace and the tests of a workflow version on them. The app, MCP and a conversation call these
 * methods, so all three have the same rights.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class TestCaseOperations {
    private final CalibrationOperations calibration;
    private final ItemTests work;
    private final ReviewService reviews;
    private final WorkflowDrafts drafts;
    private final CalibrationTrials trials;
    private final TrialHistory history;
    private final TestCaseLibrary library;
    private final Expectations expectations;
    private final LearningEntries practices;

    private static EntityNotFoundException unknownCase() {
        return new EntityNotFoundException("We could not find this test case.");
    }

    private static EntityNotFoundException unknownVersion() {
        return new EntityNotFoundException("We could not find this version of the practice.");
    }

    /**
     * Sets what a practice must find on a test case. A second admin who wrote first wins: the answer is then
     * {@code conflict} with their expectation, and nothing changed.
     */
    public CalibrationDTO.ExpectationSavedDTO setExpectation(
            long ws, long account, UUID id, CalibrationDTO.ExpectationRequestDTO body) {
        calibration.authorize(ws, account, body, true);
        // Access to the saved work is checked at each open, also for a write.
        trials.pin(ws, account, id);
        calibration.requireOpen(ws, id);
        long versionId = Long.parseLong(body.practiceVersion());
        var version = practices.versions(ws, Set.of(versionId)).get(versionId);
        if (version == null || version.type() != LearningType.PRACTICE || version.state() != LearningState.ACTIVE)
            throw unknownVersion();
        var about = body.about();
        var key = new Expectations.Key(
                id,
                version.entryId(),
                about == null ? null : Long.parseLong(about.account()),
                about == null ? null : about.role());
        // The report offers only the contributions that a test of the case judged.
        if (about != null && !history.tested(ws, id, version.entryId(), Long.parseLong(about.account()), about.role()))
            throw new EntityNotFoundException("We could not find a test of this contribution.");
        var written = expectations.write(
                ws, account, key, new Expectations.Answer(versionId, body.expected(), body.why(), body.revision()));
        var current = written.current();
        return new CalibrationDTO.ExpectationSavedDTO(
                written.saved() ? "saved" : "conflict",
                current == null
                        ? null
                        : TestCaseLibrary.shown(current, library.versions(ws, List.of(current)), account));
    }

    private record Basis(Map<Long, Version> selected, Map<Long, Long> previous) {}

    private Basis basis(long ws, long account, String workflow, String version, @Nullable String compareWith) {
        drafts.read(ws, account, workflow, version, false);
        if (compareWith != null) {
            if (compareWith.equals(version)) throw CalibrationOperations.invalid();
            drafts.read(ws, account, workflow, compareWith, false);
        }
        var selected = drafts.testBasis(ws, account, workflow, version);
        var previous =
                compareWith == null ? Map.<Long, Long>of() : drafts.testBasis(ws, account, workflow, compareWith);
        return new Basis(practices.versions(ws, Set.copyOf(selected.values())), previous);
    }

    private record Tested(UUID caseId, String practiceVersion, String version) {}

    private static Tested tested(Report report) {
        return new Tested(
                report.caseId(), report.experiment().path("practiceVersion").asString(""), report.version());
    }

    private static boolean complete(@Nullable Report report) {
        return report != null && report.limits().isEmpty();
    }

    /** The cases of the request that this admin may open now. Another case is absent, as in the list. */
    private List<UUID> opened(long ws, long account, List<UUID> ids) {
        var open = new ArrayList<UUID>();
        for (var id : new LinkedHashSet<>(ids)) {
            try {
                trials.pin(ws, account, id);
                open.add(id);
            } catch (EntityNotFoundException hidden) {
                // Absent for this admin.
            }
        }
        return open;
    }

    private record SavedTest(String practice, CalibrationDTO.TryVersionDTO request) {}

    private record SavedPlan(List<UUID> open, List<SavedTest> tests, List<CalibrationDTO.TestRefusalDTO> refused) {}

    private List<ReviewRequest> itemTests(long ws, long account, CalibrationDTO.RunTestsDTO body, Basis basis) {
        var item = Objects.requireNonNull(body.item());
        var practice = basis.selected().values().stream()
                .filter(p -> p.key().equals(item.practiceSlug()))
                .findFirst()
                .orElseThrow(TestCaseOperations::unknownVersion);
        var versions = new LinkedHashMap<String, Long>();
        versions.put(body.version(), practice.id());
        if (body.compareWith() != null) {
            var previous = basis.previous().get(practice.entryId());
            if (previous == null) throw unknownVersion();
            versions.put(body.compareWith(), previous);
        }
        var requests = new ArrayList<ReviewRequest>();
        versions.forEach((version, words) -> {
            var key = UUID.nameUUIDFromBytes((body.requestKey() + "/item/" + version).getBytes(StandardCharsets.UTF_8));
            requests.add(work.itemTest(
                    ws,
                    account,
                    item,
                    key,
                    new ReviewRequest.TestWorkflow(body.workflow(), Long.parseLong(version)),
                    words));
        });
        return requests;
    }

    private SavedPlan savedPlan(long ws, long account, CalibrationDTO.RunTestsDTO body, Basis basis) {
        var tests = new ArrayList<SavedTest>();
        var open = opened(ws, account, body.cases());
        if (open.isEmpty()) throw unknownCase();
        var stored = expectations.ofCases(ws, open);
        var compareWith = body.compareWith();
        var baseline = new HashMap<Tested, Report>();
        if (compareWith != null)
            for (var report : history.newest(ws, account, open, body.workflow(), List.of(compareWith)))
                baseline.put(tested(report), report);
        var refused = new ArrayList<CalibrationDTO.TestRefusalDTO>();
        var readable = calibration.openable(ws, open);
        for (var id : open) {
            var wanted = stored.getOrDefault(id, List.of()).stream()
                    .map(e -> e.key().practiceId())
                    .collect(Collectors.toSet());
            for (var practice : basis.selected().values()) {
                if (!wanted.contains(practice.entryId())) continue;
                if (!readable.contains(id)) {
                    refused.add(new CalibrationDTO.TestRefusalDTO(
                            id,
                            practice.key(),
                            body.version(),
                            "The test did not start because you can't open this work right now."));
                    continue;
                }
                var versions = new LinkedHashMap<String, Long>();
                versions.put(body.version(), practice.id());
                var previous = basis.previous().get(practice.entryId());
                if (compareWith != null
                        && previous != null
                        && !complete(baseline.get(new Tested(id, previous.toString(), compareWith))))
                    versions.put(compareWith, previous);
                for (var side : versions.entrySet()) {
                    var version = side.getKey();
                    var practiceVersion = side.getValue().toString();
                    var key = UUID.nameUUIDFromBytes(
                            (body.requestKey() + "/" + id + "/" + practiceVersion + "/" + version)
                                    .getBytes(StandardCharsets.UTF_8));
                    tests.add(new SavedTest(
                            practice.key(),
                            new CalibrationDTO.TryVersionDTO(
                                    body.workflow(),
                                    version,
                                    id,
                                    practiceVersion,
                                    "full",
                                    null,
                                    null,
                                    null,
                                    null,
                                    key)));
                }
            }
        }
        return new SavedPlan(open, tests, refused);
    }

    /** The estimate takes no budget and creates no review. A missing price makes the total unknown. */
    public CalibrationDTO.TestEstimateDTO estimate(long ws, long account, CalibrationDTO.RunTestsDTO body) {
        calibration.authorize(ws, account, body, true);
        var basis = basis(ws, account, body.workflow(), body.version(), body.compareWith());
        var costs = new ArrayList<Optional<BigDecimal>>();
        var refused = new ArrayList<CalibrationDTO.TestRefusalDTO>();
        if (body.item() != null) {
            for (var request : itemTests(ws, account, body, basis)) costs.add(reviews.estimateTest(request));
        } else {
            var plan = savedPlan(ws, account, body, basis);
            refused.addAll(plan.refused());
            for (var test : plan.tests()) {
                var request = test.request();
                try {
                    costs.add(trials.estimate(
                            ws,
                            account,
                            request.caseId(),
                            Long.parseLong(request.practiceVersion()),
                            new ReviewRequest.TestWorkflow(body.workflow(), Long.parseLong(request.version()))));
                } catch (ReviewRequestRejected | EntityNotFoundException | InvalidInputException failure) {
                    refused.add(new CalibrationDTO.TestRefusalDTO(
                            request.caseId(), test.practice(), request.version(), reason(failure)));
                }
            }
        }
        var total = costs.stream().anyMatch(Optional::isEmpty)
                ? null
                : costs.stream().flatMap(Optional::stream).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CalibrationDTO.TestEstimateDTO(costs.size(), total, refused);
    }

    /** A live test does not save a case. Saved tests reuse a completed comparison when the same version was tested. */
    public TestReportDTO runTests(long ws, long account, CalibrationDTO.RunTestsDTO body) {
        calibration.authorize(ws, account, body, true);
        var basis = basis(ws, account, body.workflow(), body.version(), body.compareWith());
        if (body.item() != null) {
            var requests = itemTests(ws, account, body, basis);
            var ids = requests.size() == 1
                    ? List.of(reviews.request(requests.getFirst()))
                    : reviews.compareTests(requests.getFirst(), requests.getLast());
            var started = new ArrayList<CalibrationDTO.ItemTestDTO>();
            for (int index = 0; index < requests.size(); index++) {
                var workflow = Objects.requireNonNull(requests.get(index).testWorkflow());
                started.add(new CalibrationDTO.ItemTestDTO(Long.toString(workflow.versionId()), ids.get(index)));
            }
            return new TestReportDTO(
                    body.workflow(), body.version(), body.compareWith(), started, List.of(), List.of());
        }
        var plan = savedPlan(ws, account, body, basis);
        var refused = new ArrayList<>(plan.refused());
        for (var test : plan.tests()) {
            var request = test.request();
            try {
                calibration.experiment(ws, account, request, body.requestKey());
            } catch (ReviewRequestRejected | EntityNotFoundException | InvalidInputException failure) {
                refused.add(new CalibrationDTO.TestRefusalDTO(
                        request.caseId(), test.practice(), request.version(), reason(failure)));
            }
        }
        return report(ws, account, body.compareWith(), body.workflow(), body.version(), plan.open(), basis, refused);
    }

    private static String reason(RuntimeException notStarted) {
        if (notStarted instanceof ReviewRequestRejected rejected
                && rejected.getBody().getDetail() != null)
            return rejected.getBody().getDetail();
        return "The test did not start.";
    }

    /** What the newest test of each version found on each case, beside the expectation as it stands now. */
    public TestReportDTO testReport(long ws, long account, CalibrationDTO.TestReportRequestDTO body) {
        calibration.authorize(ws, account, body, false);
        var basis = basis(ws, account, body.workflow(), body.version(), body.compareWith());
        return report(
                ws,
                account,
                body.compareWith(),
                body.workflow(),
                body.version(),
                opened(ws, account, body.cases()),
                basis,
                List.of());
    }

    private TestReportDTO report(
            long ws,
            long account,
            @Nullable String compareWith,
            String workflow,
            String version,
            List<UUID> open,
            Basis basis,
            List<CalibrationDTO.TestRefusalDTO> refused) {
        var stored = expectations.ofCases(ws, open);
        var decided = library.versions(
                ws, stored.values().stream().flatMap(List::stream).toList());
        boolean comparing = compareWith != null;
        var wanted = new ArrayList<String>(List.of(version));
        if (compareWith != null) wanted.add(compareWith);
        var tests = new HashMap<Tested, Report>();
        for (var report : history.newest(ws, account, open, workflow, wanted)) tests.put(tested(report), report);
        // Who cannot open the work now reads the outcomes without the summaries. A running test has none to withhold.
        var readable = calibration.openable(
                ws,
                tests.values().stream()
                        .filter(test -> !test.summaries().isEmpty())
                        .map(Report::caseId)
                        .collect(Collectors.toSet()));
        var rows = new ArrayList<CalibrationDTO.TestRowDTO>();
        for (var id : open) {
            var ofCase = stored.getOrDefault(id, List.of());
            for (var practice : basis.selected().values().stream()
                    .sorted(Comparator.comparing(Version::key))
                    .toList()) {
                var ofPractice = ofCase.stream()
                        .filter(e -> e.key().practiceId() == practice.entryId())
                        .toList();
                if (ofPractice.isEmpty()) continue;
                var practiceVersion = Long.toString(practice.id());
                var after = tests.get(new Tested(id, practiceVersion, version));
                var previous = basis.previous().get(practice.entryId());
                var before = previous != null && compareWith != null
                        ? tests.get(new Tested(id, previous.toString(), compareWith))
                        : null;
                for (var target : TestTargets.of(before, after)) {
                    var expectation = TestTargets.expectation(ofPractice, target);
                    var expected = expectation == null || expectation.expected() == null
                            ? null
                            : expectation.expected().name();
                    rows.add(new CalibrationDTO.TestRowDTO(
                            id,
                            practice.key(),
                            practiceVersion,
                            target.about(),
                            expectation == null ? null : TestCaseLibrary.shown(expectation, decided, account),
                            side(before, target, readable.contains(id)),
                            side(after, target, readable.contains(id)),
                            TestReading.of(
                                    expected,
                                    comparing,
                                    complete(before) ? target.outcome(before) : null,
                                    complete(after) ? target.outcome(after) : null)));
                }
            }
        }
        return new TestReportDTO(workflow, version, compareWith, List.of(), rows, refused);
    }

    private static CalibrationDTO.@Nullable TestSideDTO side(
            @Nullable Report report, TestTargets.Target target, boolean opens) {
        if (report == null) return null;
        return new CalibrationDTO.TestSideDTO(
                report.review(),
                report.run(),
                report.state(),
                target.outcome(report),
                opens ? target.summary(report) : null,
                report.limits(),
                report.cost(),
                report.createdAt());
    }
}
