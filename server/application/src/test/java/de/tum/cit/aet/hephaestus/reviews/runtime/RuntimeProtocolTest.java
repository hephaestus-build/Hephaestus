package de.tum.cit.aet.hephaestus.reviews.runtime;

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
        assertThat(RuntimeProtocol.gap("finished", "")).isEqualTo("NO_CHECK");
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
    void shouldRecognizeEachReadOperationInProgress() {
        var event = json.createObjectNode().put("kind", "progress");
        var step = event.putObject("progress")
                .put("node", "n")
                .put("attempt", 1)
                .put("at", "2027-01-01T00:00:00Z")
                .put("state", "running");
        step.putArray("path").add("n");
        for (String op : new String[] {"find", "open", "search", "follow"}) {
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
            "scope":"closes","matches":0,"pin":{"work":"7"},"query":{"op":"follow","item":"7","part":"description","relation":"closes"}}}]}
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
        claim.put("scope", "description").put("expected", "issue reference");
        ((ObjectNode) claim.path("search")).put("scope", "description");
        query.put("op", "search").put("text", "issue reference");
        RuntimeProtocol.judgment(judgment);
        query.put("item", "8");
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
        claim.put("kind", "observed").remove("search");
        claim.remove("expected");
        claim.remove("scope");
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
    }
}
