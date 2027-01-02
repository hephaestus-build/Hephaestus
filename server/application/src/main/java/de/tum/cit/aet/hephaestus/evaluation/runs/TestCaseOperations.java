package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.evaluation.cases.Expectations;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TestReportDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory.Report;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    private final WorkflowDrafts drafts;
    private final CalibrationTrials trials;
    private final TrialHistory history;
    private final TestCaseLibrary library;
    private final Expectations expectations;
    private final ReviewPracticeQueries practices;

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
        if (version == null) throw unknownVersion();
        var about = body.about();
        var key = new Expectations.Key(
                id,
                version.practiceId(),
                about == null ? null : Long.parseLong(about.account()),
                about == null ? null : about.role());
        // The report offers only the contributions that a test of the case judged.
        if (about != null
                && !history.tested(ws, id, version.practiceId(), Long.parseLong(about.account()), about.role()))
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

    /**
     * Runs one workflow version on test cases: one test for each case and each practice of the workflow that the case
     * has an expectation for. It also tests the version in use where that has no complete test, so that each reading
     * has its other side. The same key starts the same tests. A test never posts and records no review result.
     */
    public TestReportDTO runTests(long ws, long account, CalibrationDTO.RunTestsDTO body) {
        calibration.authorize(ws, account, body, true);
        var state = drafts.read(ws, account, body.workflow(), body.version(), false);
        var open = opened(ws, account, body.cases());
        if (open.isEmpty()) throw unknownCase();
        var current = practices.versions(
                ws, state.practices().values().stream().map(Long::valueOf).collect(Collectors.toSet()));
        var stored = expectations.ofCases(ws, open);
        var active = state.active();
        var baseline = new HashMap<Tested, Report>();
        if (active != null && !active.equals(body.version()))
            for (var report : history.newest(ws, account, open, body.workflow(), List.of(active)))
                baseline.put(tested(report), report);
        var refused = new ArrayList<CalibrationDTO.TestRefusalDTO>();
        var readable = calibration.openable(ws, open);
        for (var id : open) {
            var wanted = stored.getOrDefault(id, List.of()).stream()
                    .map(e -> e.key().practiceId())
                    .collect(Collectors.toSet());
            for (var practice : current.values()) {
                if (!wanted.contains(practice.practiceId())) continue;
                if (!readable.contains(id)) {
                    refused.add(new CalibrationDTO.TestRefusalDTO(
                            id,
                            practice.practiceSlug(),
                            body.version(),
                            "The test did not start because you can't open this work right now."));
                    continue;
                }
                var practiceVersion = Long.toString(practice.id());
                var versions = new ArrayList<String>();
                versions.add(body.version());
                if (active != null
                        && !active.equals(body.version())
                        && !complete(baseline.get(new Tested(id, practiceVersion, active)))) versions.add(active);
                for (var version : versions) {
                    var key = UUID.nameUUIDFromBytes(
                            (body.requestKey() + "/" + id + "/" + practiceVersion + "/" + version)
                                    .getBytes(StandardCharsets.UTF_8));
                    try {
                        calibration.experiment(
                                ws,
                                account,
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
                                        key),
                                body.requestKey());
                    } catch (ReviewRequestRejected | EntityNotFoundException | InvalidInputException notStarted) {
                        refused.add(new CalibrationDTO.TestRefusalDTO(
                                id, practice.practiceSlug(), version, reason(notStarted)));
                    }
                }
            }
        }
        return report(ws, account, state.active(), body.workflow(), body.version(), open, current, refused);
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
        var state = drafts.read(ws, account, body.workflow(), body.version(), false);
        var current = practices.versions(
                ws, state.practices().values().stream().map(Long::valueOf).collect(Collectors.toSet()));
        return report(
                ws,
                account,
                state.active(),
                body.workflow(),
                body.version(),
                opened(ws, account, body.cases()),
                current,
                List.of());
    }

    private TestReportDTO report(
            long ws,
            long account,
            @Nullable String active,
            String workflow,
            String version,
            List<UUID> open,
            Map<Long, PracticeVersionFacts> current,
            List<CalibrationDTO.TestRefusalDTO> refused) {
        var stored = expectations.ofCases(ws, open);
        var decided = library.versions(
                ws, stored.values().stream().flatMap(List::stream).toList());
        // The version in use has no other side: its tests are right or wrong, not still or now.
        boolean comparing = active != null && !active.equals(version);
        var wanted = new ArrayList<String>(List.of(version));
        if (comparing) wanted.add(active);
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
            for (var practice : current.values().stream()
                    .sorted(Comparator.comparing(PracticeVersionFacts::practiceSlug))
                    .toList()) {
                var ofPractice = ofCase.stream()
                        .filter(e -> e.key().practiceId() == practice.practiceId())
                        .toList();
                if (ofPractice.isEmpty()) continue;
                var practiceVersion = Long.toString(practice.id());
                var after = tests.get(new Tested(id, practiceVersion, version));
                var before = comparing && active != null ? tests.get(new Tested(id, practiceVersion, active)) : null;
                for (var target : TestTargets.of(before, after)) {
                    var expectation = TestTargets.expectation(ofPractice, target);
                    var expected = expectation == null || expectation.expected() == null
                            ? null
                            : expectation.expected().name();
                    rows.add(new CalibrationDTO.TestRowDTO(
                            id,
                            practice.practiceSlug(),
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
        return new TestReportDTO(workflow, version, active, rows, refused);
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
