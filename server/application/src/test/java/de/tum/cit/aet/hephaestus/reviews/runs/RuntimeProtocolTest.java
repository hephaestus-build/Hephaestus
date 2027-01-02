package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class RuntimeProtocolTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void shouldPreserveTheFirstEventAndRejectGaps() {
        assertThat(RuntimeProtocol.append(3, 4, null, "a")).isTrue();
        assertThat(RuntimeProtocol.append(3, 2, "a", "a")).isFalse();
        assertThatThrownBy(() -> RuntimeProtocol.append(3, 2, "b", "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RuntimeProtocol.append(3, 5, null, "a")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldDistinguishForgottenTargetsFromFailuresAndCancellations() {
        assertThat(RuntimeProtocol.gap("finished", "")).isEqualTo("NO_RESULT");
        assertThat(RuntimeProtocol.gap("failed", "")).isEqualTo("WORKFLOW_FAILED");
        assertThat(RuntimeProtocol.gap("canceled", "")).isEqualTo("STOPPED");
        assertThat(RuntimeProtocol.gap("failed", "WITHHELD")).isEqualTo("WITHHELD");
    }

    @Test
    void shouldRejectContradictoryOrEmptyJudgments() {
        var judgment = json.readTree("""
            {"summary":"Claim","outcome":"MET","findings":[],"evidence":[]}
            """);
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RuntimeProtocol.judgment(json.readTree("""
            {"summary":"Claim","outcome":"NOT_MET","findings":[]}
            """)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAnUnboundedOrFractionalCounter() {
        for (String value : new String[] {"0", "-1", "3.5", "2147483648", "\"1\"", "null"}) {
            var body = json.readTree("{\"attempt\":" + value + "}");
            assertThatThrownBy(() -> RuntimeProtocol.positive(body, "attempt"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldRequireTheTrustedCoverageShapeEvenOnAnUncheckedTarget() {
        var body = json.createObjectNode().put("kind", "unchecked").put("reason", "WORKFLOW_FAILED");
        var first = body.putArray("coverage").addObject();
        assertThatThrownBy(() -> RuntimeProtocol.closure(body)).hasMessage("invalid");
        first.put("step", "root");
        for (String key : new String[] {"receipts", "read", "presented", "omitted"}) first.putArray(key);
        first.putArray("observations");
        RuntimeProtocol.closure(body);
        first.put("observations", "invalid");
        assertThatThrownBy(() -> RuntimeProtocol.closure(body)).hasMessage("invalid");
        first.remove("observations");
        first.putArray("checks");
        assertThatThrownBy(() -> RuntimeProtocol.closure(body)).hasMessage("invalid");
    }

    @Test
    void shouldRequireEvidenceForEachAnswerWhateverItSays() {
        var body = (ObjectNode) json.readTree("""
                {"scopes":[{"criterion":"clarity","complete":true,"notChecked":[]}],"findings":[],
                 "coverage":[{"step":"check","receipts":[],"read":[],"presented":[],"omitted":[]}],
                 "checks":[{"n":1,"criterion":"clarity","subject":{"partType":"comment","partKey":"1",
                   "version":"v"},"status":"ANSWERED","answer":"clear","quotes":[],"searched":[{"id":"r"}],"findings":[],
                   "outputs":[{"step":"check","by":"MODEL","status":"ANSWERED","answer":"clear"}]}]}
                """);
        RuntimeProtocol.result(body);
        var check = (ObjectNode) body.at("/checks/0");
        check.putArray("searched");
        assertThatThrownBy(() -> RuntimeProtocol.result(body)).hasMessage("invalid");
        // Two looks that disagree leave no answer, so nothing has to be shown.
        check.remove("answer");
        check.put("status", "INCONCLUSIVE").put("reason", "EVALUATORS_DISAGREE").put("explanation", "They differ.");
        RuntimeProtocol.result(body);
        check.put("answer", "clear");
        assertThatThrownBy(() -> RuntimeProtocol.result(body)).hasMessage("invalid");
    }

    @Test
    void shouldRequireAReasonForEachFindingAndASeverityExactlyForANegativeOne() {
        var body = (ObjectNode) json.readTree("""
                {"scopes":[{"criterion":"clarity","complete":true,"notChecked":[]}],"checks":[],
                 "coverage":[{"step":"check","receipts":[],"read":[],"presented":[],"omitted":[]}],
                 "findings":[{"n":1,"kind":"NEGATIVE","state":"ACTIVE","subject":{"id":"item","version":"v"},
                   "statement":"Nobody tested it.","severity":"MAJOR","basis":["tested-change"],"quotes":[],
                   "searched":[{"id":"r"}]}]}
                """);
        RuntimeProtocol.result(body);
        var finding = (ObjectNode) body.at("/findings/0");
        finding.put("kind", "POSITIVE");
        assertThatThrownBy(() -> RuntimeProtocol.result(body)).hasMessage("invalid");
        finding.remove("severity");
        RuntimeProtocol.result(body);
        finding.remove("basis");
        assertThatThrownBy(() -> RuntimeProtocol.result(body)).hasMessage("invalid");
        finding.put("explanation", "It can break unnoticed.");
        RuntimeProtocol.result(body);
    }

    @Test
    void shouldRequireAReasonForEachSubjectThatACompleteListingLeavesOut() {
        var body = (ObjectNode) json.readTree("""
                {"scopes":[{"criterion":"clarity","complete":true,"notChecked":[{"reason":"INCOMPLETE"}]}],"findings":[],
                 "checks":[],"coverage":[{"step":"check","receipts":[],"read":[],"presented":[],"omitted":[]}]}
                """);
        assertThatThrownBy(() -> RuntimeProtocol.result(body)).hasMessage("invalid");
        ((ObjectNode) body.at("/scopes/0")).put("complete", false);
        RuntimeProtocol.result(body);
        ((ObjectNode) body.at("/scopes/0/notChecked/0")).put("reason", "NOT_SELECTED");
        assertThatThrownBy(() -> RuntimeProtocol.result(body)).hasMessage("invalid");
    }

    @Test
    void shouldRecognizeEachReadOperationInProgress() {
        var event = json.createObjectNode().put("kind", "progress");
        var step = event.putObject("progress")
                .put("node", "n")
                .put("attempt", 1)
                .put("at", "2027-01-01T00:00:00Z")
                .put("state", "running");
        step.putArray("path").add("n");
        for (String op : new String[] {"find", "open", "search", "follow", "history"}) {
            step.put("operation", op);
            RuntimeProtocol.event(event);
        }
        step.put("operation", "read");
        assertThatThrownBy(() -> RuntimeProtocol.event(event)).hasMessage("invalid");
    }

    @Test
    void shouldRequireTheRecordedSearchInsteadOfAnUnrelatedQuoteForAMissingReference() {
        var judgment = json.readTree("""
            {"summary":"No reference","outcome":"NOT_MET","findings":[{"kind":"missing","statement":"No reference",
            "expected":"closes","scope":"closes","quotes":[],"severity":"MINOR","search":{"status":"complete",
            "scope":"closes","matches":0,"pin":{"work":"7"},"query":{"op":"follow","item":"7","relation":"closes"}}}]}
            """);
        RuntimeProtocol.judgment(judgment);
        var claim = (ObjectNode) judgment.at("/findings/0");
        var query = (ObjectNode) claim.at("/search/query");
        query.put("incoming", true);
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
        query.remove("incoming");
        query.put("relation", "mentions");
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
        query.remove("relation");
        claim.put("scope", "text").put("expected", "issue reference");
        ((ObjectNode) claim.path("search")).put("scope", "text");
        query.put("op", "search").put("partType", "text").put("text", "issue reference");
        RuntimeProtocol.judgment(judgment);
        query.put("item", "8");
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
        claim.put("kind", "observed").remove("search");
        claim.remove("expected");
        claim.remove("scope");
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
    }
}
