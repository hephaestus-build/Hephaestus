package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PinnedReadTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode PIN = JSON.readTree("{\"work\":\"1\",\"revision\":\"head\"}");
    private static final PersonIdentity WRITER = new PersonIdentity(8, "native-56", "team-T1");

    private static PinnedRead fixture() {
        return new PinnedRead(
                PIN,
                "binding",
                new SourceOperations.Snapshot(
                        "head", Instant.EPOCH, Instant.MAX, List.of("origin"), List.of(3L), List.of(), "proof"));
    }

    @Test
    void aFrameCaptionKeepsItsKeyWithoutClaimingToHaveOpenedTheImage() {
        var query = PartReceipt.query("open", JSON.readTree("""
                {"item":"1","partType":"node"}
                """));
        var opened = JSON.readTree("""
                {"state":"opened","version":"head","content":[
                {"partType":"node","partKey":"6:7","version":"head","format":"text","content":"FRAME Checkout"},
                {"partType":"node","partKey":"6:8","version":"head","format":"image","content":"No picture"}]}
                """);
        var answer = PartReceipt.answer(fixture(), query, opened);
        assertThat(answer.path("pages").size()).isOne();
        assertThat(answer.at("/pages/0/path").asString()).isEqualTo("6:7");
        assertThat(answer.at("/pages/0/text").asString()).isEqualTo("FRAME Checkout");
        assertThat(answer.has("image")).isFalse();
    }

    @Test
    void refusesInvalidPathsAndLineRanges() {
        for (String path :
                List.of("../file", "dir/../file", "dir//file", "./file", "/file", "dir\\file", "a".repeat(1025)))
            assertThatThrownBy(() -> EvidenceQuery.path(path)).isInstanceOf(IllegalArgumentException.class);
        for (String number : List.of("0", "-1", "2147483648", "1.5", "null", "true")) {
            var range = JSON.createObjectNode();
            range.set("from", JSON.readTree(number));
            assertThatThrownBy(() -> EvidenceQuery.line(range, "from")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void onlyAnExhaustiveFirstPageCanProveAbsenceAndADiscoveryCannotQuote() {
        var work = fixture();
        var input = JSON.createObjectNode()
                .put("item", "1")
                .put("partType", "record")
                .put("text", "needle");
        var query = PartReceipt.query("search", input);
        var absent = JSON.createObjectNode().put("state", "candidates").put("completeAt", "head");
        absent.putArray("items");
        var result = PartReceipt.answer(work, query, absent);
        assertThat(result.required("pages")).isEmpty();
        var receipt = result.required("receipt");
        var step = JSON.createObjectNode().put("step", "verify");
        for (String key : List.of("omitted", "read", "presented")) step.putArray(key);
        step.putArray("receipts").add(receipt);
        var closure = JSON.createObjectNode().put("kind", "check");
        closure.set("pin", PIN);
        closure.putArray("coverage").add(step);
        var claim = closure.putObject("judgment")
                .put("outcome", "NOT_MET")
                .putArray("findings")
                .addObject()
                .put("kind", "missing")
                .put("scope", "record")
                .put("expected", "needle");
        claim.set("search", receipt);
        claim.putArray("quotes");
        assertThat(verify(work, closure, absent)).isTrue();
        claim.put("expected", "other");
        assertThat(verify(work, closure, absent)).isFalse();
        claim.put("expected", "needle");
        for (var incomplete : List.of(
                absent.deepCopy().putNull("completeAt"),
                absent.deepCopy().put("cursor", "1"),
                absent.deepCopy().put("gap", "refused"))) {
            var page = PartReceipt.answer(work, query, incomplete).required("receipt");
            assertThat(page.required("status").asString()).isEqualTo("partial");
            claim.set("search", page);
            step.putArray("receipts").add(page);
            step.set("omitted", page.required("omitted"));
            assertThat(verify(work, closure, incomplete)).isFalse();
        }
        var continued = PartReceipt.answer(work, PartReceipt.query("search", input.put("cursor", "1")), absent);
        assertThat(continued.at("/receipt/status").asString()).isEqualTo("complete");
        var first = absent.deepCopy().put("cursor", "1").put("gap", "incomplete");
        first.remove("completeAt");
        first.withArray("items").addObject().put("item", "found");
        var start = PartReceipt.answer(work, query, first).required("receipt");
        step.putArray("receipts").add(start).add(continued.required("receipt"));
        step.set("omitted", start.required("omitted"));
        claim.set("search", continued.required("receipt"));
        var replay = new EvidenceCoverage(
                work,
                (q, _) ->
                        new WorkTools.Answer(PartReceipt.answer(work, q, q.has("cursor") ? absent : first), List.of()));
        assertThat(replay.verifies(closure)).isFalse();
    }

    private static boolean verify(PinnedRead work, JsonNode closure, JsonNode result) {
        return new EvidenceCoverage(
                        work, (q, _) -> new WorkTools.Answer(PartReceipt.answer(work, q, result), List.of()))
                .verifies(closure);
    }

    @Test
    void requiresTheSameQuestionAndTheOriginalReadBeforeAContinuation() {
        var work = fixture();
        var input = JSON.createObjectNode().put("item", "1").put("partType", "record");
        var first = JSON.readTree("""
            {"state":"opened","version":"head","content":[{"partType":"record","partKey":"body","version":"head","format":"text","content":"one"}],"cursor":"1","gap":"incomplete"}
            """);
        var last = JSON.readTree("""
            {"state":"opened","version":"head","content":[{"partType":"record","partKey":"body","version":"head","format":"text","content":"two"}]}
            """);
        var start = PartReceipt.answer(work, PartReceipt.query("open", input), first)
                .required("receipt");
        var step = JSON.createObjectNode().put("step", "verify");
        step.set("omitted", start.required("omitted"));
        step.putArray("read");
        step.putArray("presented");
        var closure = JSON.createObjectNode().put("kind", "partial");
        closure.set("pin", PIN);
        closure.putArray("coverage").add(step);
        var next = input.deepCopy().put("cursor", "1");
        for (var args : List.of(
                next, next.deepCopy().put("partType", "other"), next.deepCopy().put("cursor", "2"))) {
            var receipt = PartReceipt.answer(work, PartReceipt.query("open", args), last)
                    .required("receipt");
            step.putArray("receipts").add(receipt);
            assertThat(verify(work, closure, last)).isFalse();
            step.putArray("receipts").add(start).add(receipt);
            assertThat(new EvidenceCoverage(
                                    work,
                                    (q, _) -> new WorkTools.Answer(
                                            PartReceipt.answer(work, q, q.has("cursor") ? last : first), List.of()))
                            .verifies(closure))
                    .isEqualTo(args.equals(next));
        }
    }

    @Test
    void shouldRecoverOriginalIndentationAndProseWhenTheLocationIsUnique() {
        var entry = new PinnedSources.Entry(
                "s",
                "a",
                "item/description.md",
                "  It’s fixed.\n    See here.\nagain again",
                null,
                null,
                null,
                List.of(),
                new SourceKind("scm.record"),
                null,
                List.of());
        assertThat(entry.original(1, 2, "It's fixed.\nSee here.")).isEqualTo("It’s fixed.\n    See here.");
        assertThatThrownBy(() -> entry.original(3, 3, "again")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> entry.original(1, 2, "It's fixed.")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> entry.original(2, 4, "See here.")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void replaysTheAuthorizedBytesAndRequiresTheExactRelationForAnAbsence() {
        var work = fixture();
        var opened = JSON.readTree("""
                {"state":"opened","item":"1","partType":"text","version":"head",
                "content":[{"partType":"text","partKey":"text","version":"head","format":"text","content":"the exact text"}]}
                """);
        var absent = JSON.readTree("""
                {"state":"candidates","items":[],"completeAt":"head"}
                """);
        var open = PartReceipt.query(
                "open", JSON.createObjectNode().put("item", "1").put("partType", "text"));
        var result = PartReceipt.answer(work, open, opened);
        var step = JSON.createObjectNode().put("step", "verify");
        var page = result.at("/pages/0");
        var quote = JSON.createObjectNode()
                .put("source", page.required("source").asString())
                .put("revision", "head")
                .put("from", 1)
                .put("to", 1)
                .put("quote", "exact text");
        step.putArray("read").add(quote);
        step.putArray("presented").add(quote);
        step.putArray("omitted");
        var closure = JSON.createObjectNode().put("kind", "checked");
        closure.set("pin", PIN);
        closure.putArray("coverage").add(step);
        var claim = closure.putArray("evidence")
                .addObject()
                .put("kind", "missing")
                .put("scope", "closes")
                .put("expected", "closes");
        claim.putArray("quotes").add(quote);
        var input =
                JSON.createObjectNode().put("item", "1").put("partType", "text").put("relation", "closes");
        for (var args : List.of(
                input.deepCopy().put("item", "2"),
                input.deepCopy().put("incoming", true),
                input.deepCopy().put("partKey", "subpart"),
                input.deepCopy().put("relation", "mentions"),
                input)) {
            var follow = PartReceipt.query("follow", args);
            var receipt = PartReceipt.answer(work, follow, absent).required("receipt");
            step.putArray("receipts").add(result.required("receipt")).add(receipt);
            claim.set("search", receipt);
            var check = new EvidenceCoverage(
                    work,
                    (q, _) -> new WorkTools.Answer(
                            PartReceipt.answer(work, q, q.equals(open) ? opened : absent),
                            q.equals(open) ? List.of(WRITER) : List.of()));
            assertThat(check.verifies(closure)).isEqualTo(args.equals(input));
            if (args.equals(input))
                assertThat(Objects.requireNonNull(check.cited()
                                        .get(page.required("source").asString()))
                                .writers())
                        .containsExactly(WRITER);
        }
        var part = UUID.randomUUID();
        closure.put("kind", "check");
        closure.putObject("judgment")
                .put("outcome", "NOT_MET")
                .putArray("findings")
                .add(claim);
        var saved = new EvidenceCoverage(
                work,
                (q, _) -> new WorkTools.Answer(
                        PartReceipt.answer(work, q, q.equals(open) ? opened : absent),
                        List.of(),
                        new SourceKind("work.part"),
                        q.equals(open) ? Optional.of(part) : Optional.empty()));
        assertThat(saved.verifies(closure)).isTrue();
        assertThat(saved.findings()).containsExactly(Set.of(part));
        quote.put("quote", "never read");
        assertThat(saved.verifies(closure)).isFalse();
    }
}
