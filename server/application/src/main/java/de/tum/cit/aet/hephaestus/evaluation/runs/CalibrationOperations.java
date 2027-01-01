package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TrialViewDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.WorkflowConversationViewDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.WorkflowViewDTO;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.review.OpenCases;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class CalibrationOperations {
    private static final String METHOD = "workflow.ts";
    private static final String CRITERIA = "criteria.json";
    private static final Set<String> FILES = Set.of(METHOD, CRITERIA);

    private final WorkflowDrafts drafts;
    private final WorkflowAdoption adoption;
    private final CalibrationTrials trials;
    private final TrialHistory history;
    private final WorkflowConversations conversations;
    private final OpenCases openCases;
    private final StandingWorkspaceAccess access;
    private final WorkspaceAdminAssurance assurance;
    private final Validator validator;
    private final RuntimeClient client;
    private final JsonMapper json;

    void authorize(long ws, long account, Object input, boolean sensitive) {
        authorize(ws, account);
        validate(input);
        if (sensitive) assurance.require(true);
    }

    void authorize(long ws, long account) {
        if (PersonAct.fromPrincipal().requireSelf() != account || !access.mayAdminister(ws, account))
            throw new IllegalArgumentException("denied");
    }

    /** The cases of these whose work the person behind the request can open now. Never call it inside a transaction. */
    Set<UUID> openable(long ws, Collection<UUID> cases) {
        return openCases.among(PersonAct.fromPrincipal(), ws, cases);
    }

    void requireOpen(long ws, UUID saved) {
        if (!openable(ws, List.of(saved)).contains(saved))
            throw new EntityNotFoundException("We could not find this test case.");
    }

    public List<CalibrationDTO.WorkflowSummaryDTO> listWorkflows(long ws, long account) {
        authorize(ws, account);
        return drafts.list(ws, account).stream()
                .map(s -> new CalibrationDTO.WorkflowSummaryDTO(s.key(), s.name(), s.active(), s.draft()))
                .toList();
    }

    private void validate(Object input) {
        if (!validator.validate(input).isEmpty()) throw invalid();
    }

    static InvalidInputException invalid() {
        return new InvalidInputException("Check the workflow, version and inputs for this action.");
    }

    public WorkflowViewDTO workflow(long ws, long account, CalibrationDTO.WorkflowSelectionDTO body) {
        authorize(ws, account, body, false);
        return adoption.view(ws, account, body.workflow(), body.version(), "current");
    }

    public WorkflowViewDTO edit(long ws, long account, CalibrationDTO.EditDTO body) {
        authorize(ws, account, body, true);
        return adoption.view(ws, account, body.workflow(), null, save(ws, account, body) ? "saved" : "conflict");
    }

    static String replace(String text, String find, String replacement) {
        int first = text.indexOf(find);
        if (find.isEmpty() || first < 0 || text.indexOf(find, first + 1) >= 0)
            throw new InvalidInputException("Choose text that occurs exactly once.");
        return text.substring(0, first) + replacement + text.substring(first + find.length());
    }

    boolean save(long ws, long account, CalibrationDTO.EditDTO body) {
        validate(body);
        var key = body.workflow();
        var state = drafts.read(ws, account, key, null, false);
        if (!Objects.equals(state.draft(), body.expectedVersion())
                || state.draftRevision() != body.draftRevision()
                || !state.practices().equals(body.practices())) return false;
        Map<String, String> files;
        switch (body.op()) {
            case "write" -> {
                if (body.files() == null
                        || body.version() != null
                        || body.path() != null
                        || body.find() != null
                        || body.replacement() != null) throw invalid();
                files = body.files();
            }
            case "restore" -> {
                if (body.version() == null
                        || body.files() != null
                        || body.path() != null
                        || body.find() != null
                        || body.replacement() != null) throw invalid();
                files = drafts.read(ws, account, key, body.version(), false).files();
            }
            case "replace" -> {
                var path = Objects.requireNonNullElse(body.path(), "");
                var current = state.files().get(path);
                if (current == null
                        || body.files() != null
                        || body.version() != null
                        || body.find() == null
                        || body.replacement() == null) throw invalid();
                files = new TreeMap<>(state.files());
                files.put(path, replace(current, body.find(), body.replacement()));
            }
            default -> throw invalid();
        }
        if (files.isEmpty() || !FILES.containsAll(files.keySet())) throw invalid();
        for (var text : files.values())
            if (text == null || text.isBlank() || text.length() > 262144 || text.indexOf(0) >= 0) throw invalid();
        return drafts.edit(
                ws,
                account,
                key,
                new WorkflowDrafts.Edit(
                        body.expectedVersion(),
                        body.draftRevision(),
                        body.practices(),
                        files,
                        compile(ws, account, key, files.get(METHOD), files, state.declarations())));
    }

    private JsonNode compile(
            long ws,
            long account,
            String key,
            @Nullable String source,
            Map<String, String> files,
            JsonNode declarations) {
        return client.compile(ws, account, key, source, criteria(files.get(CRITERIA)), declarations);
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser can quote the submitted file.
    private @Nullable JsonNode criteria(@Nullable String text) {
        try {
            return text == null ? null : json.readTree(text);
        } catch (JacksonException unreadable) {
            throw new InvalidInputException("Write " + CRITERIA + " as valid JSON.");
        }
    }

    public WorkflowViewDTO setting(long ws, long account, CalibrationDTO.SettingDTO body) {
        authorize(ws, account, body, true);
        return adoption.view(
                ws, account, body.workflow(), null, adoption.configure(ws, account, body) ? "saved" : "conflict");
    }

    public WorkflowViewDTO adopt(long ws, long account, CalibrationDTO.AdoptDTO body) {
        authorize(ws, account, body, true);
        return adoption.view(
                ws, account, body.workflow(), null, adoption.adopt(ws, account, body) ? "adopted" : "conflict");
    }

    public TrialViewDTO tryVersion(long ws, long account, CalibrationDTO.TryVersionDTO body) {
        authorize(ws, account, body, true);
        requireOpen(ws, body.caseId());
        return experiment(ws, account, body);
    }

    TrialViewDTO experiment(long ws, long account, CalibrationDTO.TryVersionDTO body) {
        return experiment(ws, account, body, null);
    }

    TrialViewDTO experiment(long ws, long account, CalibrationDTO.TryVersionDTO body, @Nullable UUID testRun) {
        validate(body);
        if (body.conversationId() != null)
            conversations.scope(ws, account, body.conversationId(), body.workflow(), body.caseId());
        var state = drafts.read(ws, account, body.workflow(), body.version(), false);
        var spec = json.createObjectNode()
                .put("workflow", body.workflow())
                .put("version", body.version())
                .put("mode", body.mode())
                .put("revision", state.revision())
                .put("draftRevision", state.draftRevision())
                .put("practiceVersion", body.practiceVersion());
        if (state.active() != null) spec.put("base", state.active());
        spec.set("practices", json.valueToTree(state.practices()));
        if (body.conversationId() != null)
            spec.put("conversationId", body.conversationId().toString());
        if (testRun != null) spec.put("testRun", testRun.toString());
        if (body.mode().equals("probe") != (body.source() != null)) throw invalid();
        if (body.source() != null)
            spec.set(
                    "probe", compile(ws, account, body.workflow(), body.source(), state.files(), state.declarations()));
        if (body.sourceRun() != null) {
            var original = history.read(ws, account, body.sourceRun());
            if (!original.caseId().equals(body.caseId())
                    || !original.workflow().equals(body.workflow())
                    || !body.practiceVersion()
                            .equals(original.experiment()
                                    .path("practiceVersion")
                                    .asString(""))) throw invalid();
            spec.put("sourceRun", body.sourceRun().toString());
            if (!body.mode().equals("full")) {
                if (body.mode().equals("probe") || body.path() == null) throw invalid();
                spec.put("path", body.path());
                spec.set("originalOutput", reference(original, body.path()));
            } else if (body.path() != null) throw invalid();
        } else if (body.path() != null
                || !(body.mode().equals("full") || body.mode().equals("probe"))) throw invalid();
        var digest = new CanonicalDigest()
                .add("calibration")
                .add(Long.toString(account))
                .add(json.writeValueAsString(body))
                .hex();
        var review = trials.start(
                ws,
                account,
                new CalibrationTrials.Start(
                        body.caseId(), Long.parseLong(body.practiceVersion()), body.requestKey(), digest, spec));
        var run = history.run(ws, review);
        if (body.conversationId() != null) {
            // A stop can race the commit that makes the new run visible to stopConversation.
            try {
                conversations.scope(ws, account, body.conversationId(), body.workflow(), body.caseId());
            } catch (IllegalArgumentException denied) {
                history.cancel(ws, account, run, body.conversationId());
                throw denied;
            }
        }
        return inspect(ws, account, run, null);
    }

    private static JsonNode reference(TrialHistory.Report report, String path) {
        return report.steps().stream()
                .filter(s -> s.has("detail")
                        && s.path("attempt").asInt() == 1
                        && "finished".equals(s.path("state").asString(""))
                        && path.equals(s.path("path").toString()))
                .map(s -> s.path("detail"))
                .findFirst()
                .orElseThrow(CalibrationOperations::invalid);
    }

    public List<TrialViewDTO> listCalibrationReports(long ws, long account, UUID caseId, String practiceVersion) {
        authorize(ws, account);
        if (!practiceVersion.matches("[1-9][0-9]{0,17}")) throw invalid();
        trials.pin(ws, account, caseId);
        var runs = history.recent(ws, account, caseId, practiceVersion);
        if (runs.isEmpty()) return List.of();
        boolean opens = openable(ws, List.of(caseId)).contains(caseId);
        return runs.stream()
                .map(run -> inspect(ws, account, run, null, _ -> opens))
                .toList();
    }

    public TrialViewDTO report(long ws, long account, CalibrationDTO.ReportDTO body) {
        authorize(ws, account, body, false);
        return inspect(
                ws,
                account,
                body.run(),
                body.path(),
                saved -> openable(ws, List.of(saved)).contains(saved));
    }

    /** A test for a conversation or for a person whose access to the work was just checked. */
    TrialViewDTO inspect(long ws, long account, UUID run, @Nullable String path) {
        return inspect(ws, account, run, path, null);
    }

    /**
     * @param reader whether the admin who reads this report can open the work of the case now. Who cannot reads the
     *     outcomes without the summaries and the steps. A conversation has no reader.
     */
    private TrialViewDTO inspect(
            long ws, long account, UUID run, @Nullable String path, @Nullable Predicate<UUID> reader) {
        boolean adminReport = reader != null;
        var r = history.read(ws, account, run);
        boolean opens = reader == null || reader.test(r.caseId());
        var spec = r.experiment();
        var source = spec.hasNonNull("sourceRun")
                ? UUID.fromString(spec.path("sourceRun").asString())
                : null;
        var steps = new ArrayList<CalibrationDTO.StepDTO>();
        var ref = path == null || !opens ? null : reference(r, path);
        for (var step : opens ? r.steps() : List.<JsonNode>of()) {
            String detail = ref != null && ref.equals(step.path("detail"))
                    ? history.detail(ws, account, adminReport ? PersonAct.fromPrincipal() : null, run, ref)
                    : null;
            steps.add(new CalibrationDTO.StepDTO(
                    step.path("path").toString(),
                    step.path("state").asString(),
                    step.path("attempt").asInt(),
                    detail));
        }
        var gains = new ArrayList<String>();
        var regressions = new ArrayList<String>();
        var pairs = new ArrayList<CalibrationDTO.PairDTO>();
        var expected = adminReport
                ? trials.currentExpected(
                                ws,
                                account,
                                r.caseId(),
                                spec.required("practiceVersion").asString())
                        .orElse(null)
                : null;
        var before = source == null ? null : history.read(ws, account, source);
        String finding = r.limits().isEmpty() ? "tested" : "incomplete";
        if (expected != null
                && before != null
                && "fault".equals(before.experiment().path("mode").asString(""))
                && "full".equals(spec.path("mode").asString(""))) {
            var original = history.read(
                    ws,
                    account,
                    UUID.fromString(before.experiment().required("sourceRun").asString()));
            if (CalibrationProof.repaired(original, before, r, expected)) finding = "repaired";
            before = original;
        }
        var keys = new TreeSet<>(r.outcomes().keySet());
        if (before != null) keys.addAll(before.outcomes().keySet());
        for (String key : keys) {
            var prior = before == null ? null : before.outcomes().get(key);
            var current = r.outcomes().get(key);
            pairs.add(new CalibrationDTO.PairDTO(
                    key,
                    prior,
                    current,
                    before == null || !opens ? null : before.summaries().get(key),
                    opens ? r.summaries().get(key) : null));
            if (before == null || expected == null) continue;
            if ((prior != null && current == null) || (expected.equals(prior) && !expected.equals(current)))
                regressions.add(key);
            if (prior != null
                    && !expected.equals(prior)
                    && expected.equals(current)
                    && r.limits().isEmpty()) gains.add(key);
        }
        return new TrialViewDTO(
                r.review(),
                run,
                r.state(),
                spec.path("mode").asString("full"),
                r.version(),
                source,
                steps,
                List.copyOf(r.outcomes().values()),
                gains,
                regressions,
                r.limits(),
                r.cost(),
                finding,
                r.caseId(),
                expected,
                pairs,
                spec.required("practiceVersion").asString());
    }

    public WorkflowConversationViewDTO open(long ws, long account, CalibrationDTO.OpenDTO body) {
        authorize(ws, account, body, true);
        if (body.caseId() != null) requireOpen(ws, body.caseId());
        if (body.sourceRun() != null)
            requireOpen(ws, history.read(ws, account, body.sourceRun()).caseId());
        return conversations.open(ws, account, body);
    }

    public WorkflowConversationViewDTO conversation(
            long ws, long account, CalibrationDTO.WorkflowConversationRefDTO body) {
        authorize(ws, account, body, false);
        return shown(ws, conversations.view(ws, account, body.conversationId()));
    }

    public WorkflowConversationViewDTO steer(long ws, long account, CalibrationDTO.SteerDTO body) {
        authorize(ws, account, body, true);
        requireOpenConversation(ws, account, body.conversationId());
        return conversations.event(ws, account, body.conversationId(), "say", body.text(), body.requestKey());
    }

    public WorkflowConversationViewDTO stop(long ws, long account, CalibrationDTO.WorkflowConversationRefDTO body) {
        authorize(ws, account, body, false);
        return shown(ws, conversations.event(ws, account, body.conversationId(), "stop", null, UUID.randomUUID()));
    }

    public WorkflowConversationViewDTO resume(long ws, long account, CalibrationDTO.WorkflowConversationRefDTO body) {
        authorize(ws, account, body, true);
        requireOpenConversation(ws, account, body.conversationId());
        return conversations.event(ws, account, body.conversationId(), "resume", null, UUID.randomUUID());
    }

    private void requireOpenConversation(long ws, long account, UUID conversation) {
        conversations.savedCase(ws, account, conversation).ifPresent(saved -> requireOpen(ws, saved));
    }

    /** The messages can quote the work. Who cannot open it now can still stop the conversation. */
    private WorkflowConversationViewDTO shown(long ws, WorkflowConversationViewDTO view) {
        var saved = view.caseId();
        if (saved == null || openable(ws, List.of(saved)).contains(saved)) return view;
        return new WorkflowConversationViewDTO(
                view.conversationId(),
                view.workflow(),
                saved,
                view.sourceRun(),
                view.state(),
                view.position(),
                List.of());
    }
}
