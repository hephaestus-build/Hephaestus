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
        RuntimeProtocol.closure(body);
        first.put("override", "complete");
        assertThatThrownBy(() -> RuntimeProtocol.closure(body)).hasMessage("invalid");
    }

    @Test
    void shouldRequireTheRecordedSearchInsteadOfAnUnrelatedQuoteForAMissingReference() {
        var judgment = json.readTree("""
            {"summary":"No reference","outcome":"NOT_MET","findings":[{"kind":"missing","statement":"No reference",
            "expected":"issue reference","scope":"record","quotes":[],"severity":"MINOR","search":{"status":"complete",
            "scope":"record","matches":0,"query":{"op":"search","scope":"record","mode":"issueReference","pattern":"issue reference"}}}]}
            """);
        RuntimeProtocol.judgment(judgment);
        var claim = (ObjectNode) judgment.at("/problems/0");
        claim.put("kind", "observed").remove("search");
        claim.remove("expected");
        claim.remove("scope");
        assertThatThrownBy(() -> RuntimeProtocol.judgment(judgment)).hasMessage("invalid");
    }
}
