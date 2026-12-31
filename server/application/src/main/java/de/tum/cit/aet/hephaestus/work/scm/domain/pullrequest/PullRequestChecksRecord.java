package de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemChecks;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The checks source record shared by item capture and the workspace folder. */
public final class PullRequestChecksRecord {
    public static final SourceKind KIND = new SourceKind("scm.pull-request.checks");
    public static final String FILE_NAME = "checks.json";
    private static final List<String> FIELDS = List.of("head_checks", "head_check_runs", "merge_state_status");

    private PullRequestChecksRecord() {}

    public static ObjectNode current(PullRequest pull, String head) {
        String merge = head.equals(pull.getHeadRefOid()) && pull.getMergeStateStatus() != null
                ? pull.getMergeStateStatus().name()
                : null;
        return render(head, pull.getHeadCheckState(), pull.getHeadCheckSha(), merge, pull.getHeadCheckRuns());
    }

    /**
     * For a tool that names no single runs.
     *
     * @param stateHead the commit that {@code state} is about
     */
    public static ObjectNode current(
            String head, @Nullable CheckState state, @Nullable String stateHead, @Nullable String merge) {
        return render(head, state, stateHead, merge, null);
    }

    /** A retained occasion supplies its own status; today's mirror never joins it. */
    public static ObjectNode retained(ObjectNode record) {
        ObjectNode checks = JsonNodeFactory.instance.objectNode();
        for (String field : List.of("basis", "commit_sha", "head_checks", "head_check_runs", "merge_state_status")) {
            if (record.has(field)) checks.set(field, record.get(field).deepCopy());
        }
        return checks;
    }

    /**
     * What a checks record says about readiness: the same record that capture writes, so a practice that waits for
     * the checks runs on the evidence it will read.
     */
    public static ItemChecks readiness(ObjectNode checks) {
        JsonNode runs = checks.path("head_check_runs");
        if (runs.isObject()) {
            if (HeadCheckRuns.AWAITING_APPROVAL.equals(runs.path("limitation").asString(null)))
                return ItemChecks.AWAITING_APPROVAL;
            JsonNode listed = runs.path("runs");
            if (runs.path("complete").asBoolean(false)) {
                if (listed.isEmpty()) return ItemChecks.NONE_REPORTED;
                boolean finished = true;
                for (JsonNode run : listed) finished &= run.path("finished").asBoolean(false);
                if (finished) return ItemChecks.SETTLED;
            }
            return ItemChecks.PENDING;
        }
        String state = checks.path("head_checks").asString(null);
        // A rollup that ended before its runs were listed waits for that read, which records the checks
        // event.
        return state == null || state.equals(CheckState.NONE.name()) ? ItemChecks.NONE_REPORTED : ItemChecks.PENDING;
    }

    public static ObjectNode core(ObjectNode record) {
        ObjectNode core = record.deepCopy();
        core.remove(FIELDS);
        core.remove(List.of("head_check_state", "head_check_sha", "head_check_observed_at", "review_decision"));
        return core;
    }

    /**
     * The record of the present head from a tool's own row.
     *
     * @param stateHead the commit that {@code state} is about
     */
    public static ObjectNode current(
            String head,
            @Nullable CheckState state,
            @Nullable String stateHead,
            @Nullable String merge,
            @Nullable HeadCheckRuns runs) {
        return render(head, state, stateHead, merge, runs);
    }

    /** The workspace projection receives stored column names rather than an entity. */
    public static Optional<ObjectNode> mirrored(ObjectNode row, ObjectMapper mapper) {
        String head = row.path("head_ref_oid").asString("");
        if (head.isEmpty()) return Optional.empty();
        JsonNode storedRuns = row.path("head_check_runs");
        HeadCheckRuns runs = storedRuns.isObject() ? mapper.treeToValue(storedRuns, HeadCheckRuns.class) : null;
        JsonNode state = row.path("head_check_state");
        ObjectNode record = render(
                head,
                state.isString() ? CheckState.valueOf(state.asString()) : null,
                row.path("head_check_sha").asString(null),
                row.path("merge_state_status").asString(null),
                runs);
        var basis = record.putObject("basis");
        basis.put("other_fields", "MIRROR");
        if (row.path("synced_at").isString()) basis.set("mirror_synced_at", row.get("synced_at"));
        return Optional.of(record);
    }

    private static ObjectNode render(
            String head,
            @Nullable CheckState state,
            @Nullable String stateHead,
            @Nullable String merge,
            @Nullable HeadCheckRuns checkRuns) {
        ObjectNode record = JsonNodeFactory.instance.objectNode();
        record.put("commit_sha", head);
        if (state != null && head.equals(stateHead)) {
            CheckState effective =
                    checkRuns != null && checkRuns.sha().equals(stateHead) ? checkRuns.effectiveState(state) : state;
            record.put("head_checks", effective.name());
        }
        if (merge != null) record.put("merge_state_status", merge);
        if (checkRuns != null && head.equals(checkRuns.sha())) {
            ObjectNode node = record.putObject("head_check_runs");
            node.put("complete", checkRuns.complete());
            if (checkRuns.limitation() != null) node.put("limitation", checkRuns.limitation());
            node.put("observed_at", checkRuns.observedAt().toString());
            var runs = node.putArray("runs");
            for (HeadCheckRuns.Run run : checkRuns.runs()) {
                ObjectNode entry = runs.addObject();
                var occurrence = run.occurrence();
                if (occurrence != null) {
                    entry.put("kind", occurrence.kind().name());
                    entry.put("node_id", occurrence.nodeId());
                    entry.put("status", occurrence.status());
                    if (occurrence.appId() != null) entry.put("app_id", occurrence.appId());
                    if (occurrence.conclusion() != null) entry.put("conclusion", occurrence.conclusion());
                }
                entry.put("name", run.name());
                if (run.group() != null) entry.put("group", run.group());
                entry.put("state", run.state());
                entry.put("finished", run.finished());
                if (run.url() != null) entry.put("url", run.url());
                if (run.startedAt() != null)
                    entry.put("started_at", run.startedAt().toString());
                if (run.finishedAt() != null)
                    entry.put("finished_at", run.finishedAt().toString());
            }
        }
        return record;
    }
}
