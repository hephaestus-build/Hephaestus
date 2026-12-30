package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.AdoptDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.AdoptionDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.CaseDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.SettingDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.VersionDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.WorkflowViewDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts.State;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.reviews.spi.TrialFinished;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class WorkflowAdoption {
    private final WorkflowDrafts drafts;
    private final RuntimePackages packages;
    private final TrialHistory history;
    private final CalibrationTrials trials;
    private final Clock clock;
    private final JsonMapper json;
    private final TransactionOperations transactions;

    private static SettingDTO manual(String key, long revision) {
        return new SettingDTO(key, revision, "manual", List.of(), false, null);
    }

    private SettingDTO policy(State s, String key) {
        return s.setting() == null
                ? manual(key, 0)
                : json.treeToValue(Objects.requireNonNull(s.setting()).required("policy"), SettingDTO.class);
    }

    private static long owner(State state) {
        return Objects.requireNonNullElse(state.policyOwner(), 0L);
    }

    private String expected(long ws, long account, CaseDTO c) {
        Instant at;
        try {
            at = Instant.parse(c.expectationVersion());
        } catch (DateTimeParseException invalid) {
            throw new InvalidInputException("Choose the current expected answer.", invalid);
        }
        if (account <= 0) throw unavailable();
        return trials.expected(ws, account, c.id(), at).orElseThrow(WorkflowAdoption::unavailable);
    }

    private static InvalidInputException unavailable() {
        return new InvalidInputException("Choose a saved case with a current expected answer.");
    }

    private static @Nullable String paused(State state) {
        var setting = state.setting();
        return setting == null ? null : setting.path("paused").asString(null);
    }

    private boolean pauseIfChanged(long ws, long admin, State state, SettingDTO setting) {
        if (!setting.mode().equals("automatic") || paused(state) != null) return false;
        for (var criterion : setting.cases()) {
            try {
                expected(ws, owner(state), criterion);
            } catch (EntityNotFoundException | InvalidInputException unavailable) {
                var frozen = json.createObjectNode()
                        .put("paused", "CASE_UNAVAILABLE_OR_CHANGED")
                        .put("replace", criterion.id().toString());
                frozen.set("policy", json.valueToTree(revise(setting, state.revision() + 1)));
                drafts.decide(
                        ws, admin, setting.workflow(), state, new WorkflowDrafts.Decision(frozen, null, null, true));
                return true;
            }
        }
        return false;
    }

    private static SettingDTO revise(SettingDTO s, long revision) {
        return new SettingDTO(s.workflow(), revision, s.mode(), s.cases(), s.requireRepair(), s.maxCostUsd());
    }

    private boolean save(
            long ws, long account, State s, SettingDTO next, @Nullable AdoptionDTO adoption, boolean automatic) {
        var frozen = json.createObjectNode();
        frozen.set("policy", json.valueToTree(revise(next, s.revision() + 1)));
        return drafts.decide(
                ws,
                account,
                next.workflow(),
                s,
                new WorkflowDrafts.Decision(
                        frozen,
                        adoption == null ? null : adoption.to(),
                        adoption == null ? null : json.valueToTree(adoption),
                        automatic));
    }

    WorkflowViewDTO view(long ws, long account, String key, @Nullable String version, String status) {
        var s = drafts.read(ws, account, key, version, false);
        var setting = policy(s, key);
        if (pauseIfChanged(ws, account, s, setting)) {
            s = drafts.read(ws, account, key, version, false);
            setting = policy(s, key);
        }
        var paused = paused(s);
        var versions = s.versions().stream()
                .map(v -> new VersionDTO(v.id(), v.version(), v.digest(), v.runnable(), v.createdAt()))
                .toList();
        return new WorkflowViewDTO(
                key,
                status,
                s.active(),
                s.draft(),
                s.draftRevision(),
                s.version(),
                s.files(),
                s.practices(),
                versions,
                setting,
                paused,
                s.history().stream()
                        .map(n -> json.treeToValue(n, AdoptionDTO.class))
                        .toList(),
                s.graph());
    }

    @Transactional
    public boolean configure(long ws, long account, SettingDTO body) {
        var s = drafts.read(ws, account, body.workflow(), null, true);
        if (s.revision() != body.revision()) return false;
        if (body.mode().equals("automatic")) {
            if (body.cases().isEmpty()
                    || body.maxCostUsd() == null
                    || body.cases().stream().map(CaseDTO::id).distinct().count()
                            != body.cases().size())
                throw new InvalidInputException("Choose distinct cases and a cost limit.");
            var prior = s.setting();
            if (prior != null
                    && prior.hasNonNull("replace")
                    && body.cases().stream()
                            .anyMatch(c -> c.id().toString()
                                    .equals(prior.path("replace").asString())))
                throw new InvalidInputException("Replace the unavailable case before you resume automatic adoption.");
            for (var c : body.cases()) expected(ws, account, c);
        } else if (!body.cases().isEmpty() || body.requireRepair() || body.maxCostUsd() != null)
            throw new InvalidInputException("Remove the automatic conditions for manual adoption.");
        return save(ws, account, s, body, null, false);
    }

    @Transactional
    public boolean adopt(long ws, long account, AdoptDTO body) {
        var s = drafts.read(ws, account, body.workflow(), null, true);
        if (!Objects.equals(body.expectedActive(), s.active())
                || body.expectedSetting() != s.revision()
                || !s.practices().equals(body.practices())) return false;
        var limits = new ArrayList<String>();
        if (body.runs().isEmpty()) limits.add("NO_TRIAL");
        for (var run : body.runs()) {
            var r = history.read(ws, account, run);
            if (!r.workflow().equals(body.workflow()) || !r.version().equals(body.version()))
                throw new InvalidInputException("Choose a trial of this version.");
            limits.addAll(r.limits());
            if (!"full".equals(r.experiment().path("mode").asString(""))) limits.add("LIMITED_TRIAL");
        }
        var adoption = new AdoptionDTO(
                s.active(), body.version(), clock.instant(), "admin", policy(s, body.workflow()), body.runs(), limits);
        return save(ws, account, s, manual(body.workflow(), s.revision()), adoption, false);
    }

    /** A repeated delivery changes nothing: the version that an earlier one adopted is then the active one. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void completed(TrialFinished event) {
        try {
            transactions.executeWithoutResult(status -> adoptProven(event));
        } catch (EntityNotFoundException | InvalidInputException gone) {
            // The workflow, a case or the requester's access went away after the trial, so no proof is left to adopt.
            log.info(
                    "No automatic adoption after a trial: reviewId={}, reason={}",
                    event.reviewId(),
                    gone.getClass().getSimpleName());
        }
    }

    private void adoptProven(TrialFinished event) {
        long ws = event.workspaceId();
        long account = event.accountId();
        String key = event.workflow();
        var state = drafts.read(ws, account, key, null, true);
        var setting = policy(state, key);
        String draft = state.draft();
        if (owner(state) != account
                || !"automatic".equals(setting.mode())
                || paused(state) != null
                || pauseIfChanged(ws, account, state, setting)
                || draft == null
                || draft.equals(state.active())) return;
        var reports = history.latest(
                ws, account, setting.cases().stream().map(CaseDTO::id).toList(), key, draft, state.revision());
        var proof = new ArrayList<Report>();
        var digest = packages.published(ws, Long.parseLong(draft))
                .orElseThrow()
                .version()
                .required("digest")
                .asString();
        for (var c : setting.cases()) {
            var expected = expected(ws, account, c);
            var pair = reports.stream().filter(r -> c.id().equals(r.caseId())).toList();
            var full = mode(pair, "full");
            if (full == null || !CalibrationProof.passes(full, expected)) return;
            proof.add(full);
            if (setting.requireRepair()) {
                var fault = mode(pair, "fault");
                if (fault == null) return;
                var original = history.read(
                        ws,
                        account,
                        UUID.fromString(fault.experiment().required("sourceRun").asString()));
                if (!CalibrationProof.repaired(original, fault, full, expected)) return;
                proof.add(fault);
            }
        }
        if (!CalibrationProof.affordable(proof, setting.maxCostUsd())
                || proof.stream()
                        .anyMatch(r -> !CalibrationProof.candidate(
                                r,
                                key,
                                draft,
                                state.revision(),
                                state.draftRevision(),
                                state.active(),
                                state.practices(),
                                digest))) return;
        var adoption = new AdoptionDTO(
                state.active(),
                draft,
                clock.instant(),
                "automatic",
                setting,
                proof.stream().map(Report::run).toList(),
                List.of());
        save(ws, account, state, setting, adoption, true);
    }

    private static @Nullable Report mode(List<Report> reports, String mode) {
        return reports.stream()
                .filter(r -> mode.equals(r.experiment().path("mode").asString("")))
                .findFirst()
                .orElse(null);
    }
}
