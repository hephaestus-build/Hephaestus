package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class PinnedReadTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode PIN = JSON.readTree("{\"work\":\"1\",\"revision\":\"head\"}");
    private static final String TEXT = "line one\n  a.repeat(2);\n  end\n";

    private static PinnedRead fixture(int count, String status) {
        return fixture(count, status, TEXT);
    }

    private static PinnedRead fixture(int count, String status, String first) {
        var entries = IntStream.range(0, count)
                .mapToObj(i -> new SourceOperations.Entry(
                        "s" + i,
                        "rev",
                        "src/A" + i + ".java",
                        i == 0 ? first : TEXT,
                        "author",
                        null,
                        "head",
                        List.of("repeat"),
                        new SourceKind("scm.repository.tree"),
                        null,
                        List.of()))
                .toList();
        return new PinnedRead(
                PIN,
                "binding",
                new SourceOperations.Snapshot(
                        "head",
                        Instant.EPOCH,
                        Instant.MAX,
                        List.of("origin"),
                        List.of(3L),
                        List.of(new SourceOperations.Section("repository", status, entries, List.of())),
                        "proof"));
    }

    private static ObjectNode search() {
        return JSON.createObjectNode()
                .put("op", "search")
                .put("scope", "repository")
                .put("mode", "literal")
                .put("pattern", "repeat");
    }

    @Test
    void shouldPreserveOriginalLinesAndAuthorWhenReadingRanges() {
        var read = fixture(1, "complete").read(JSON.readTree("""
                {"op":"range","path":"src/A0.java","from":2,"to":3}
                """));
        assertThat(read.at("/pages/0/text").asString()).isEqualTo("  a.repeat(2);\n  end");
        assertThat(read.at("/pages/0/author").asString()).isEqualTo("author");
        assertThat(read.at("/pages/0/revision").asString()).isEqualTo("rev");
        assertThat(read.at("/receipt/status").asString()).isEqualTo("complete");
    }

    @Test
    void shouldRejectTraversalWrongVariantsAndUnboundedQueriesWhenReading() {
        var work = fixture(1, "complete");
        for (String invalid : List.of("""
                {"op":"range","path":"../x","from":1,"to":2}
                """, """
                {"op":"range","path":"src/A0.java","from":3,"to":2}
                """, """
                {"op":"range","path":"src/A0.java","from":1,"to":99}
                """, """
                {"op":"source","scope":"record","base":"extra"}
                """, """
                {"op":"search","scope":"tests","mode":"regex","pattern":"(a+)+$"}
                """)) {
            assertThatThrownBy(() -> work.read(JSON.readTree(invalid))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldBindContinuationWhenThePatternChanges() {
        var work = fixture(150, "complete");
        var first = work.read(search());
        assertThat(first.at("/receipt/status").asString()).isEqualTo("partial");
        String cursor = first.at("/receipt/cursor").asString();
        var next = work.read(search().put("cursor", cursor));
        assertThat(next.at("/pages/0/source").asString())
                .isEqualTo("s" + first.path("pages").size());
        assertThatThrownBy(() -> work.read(search().put("cursor", cursor).put("pattern", "other")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepAnOmittedMatchOnTheFinalPageAndStillReturnLaterMatches() {
        var work = fixture(130, "complete", "repeat".repeat(22000));
        var first = work.read(search());
        var second =
                work.read(search().put("cursor", first.at("/receipt/cursor").asString()));
        var last = work.read(search().put("cursor", second.at("/receipt/cursor").asString()));

        assertThat(last.at("/pages/0/source").asString()).isEqualTo("s129");
        assertThat(last.at("/receipt/status").asString()).isEqualTo("partial");
        assertThat(last.at("/receipt/omitted/0/reason").asString()).isEqualTo("INCOMPLETE");
        assertThat(last.at("/receipt/cursor").isMissingNode()).isTrue();
    }

    @Test
    void shouldRequireTheOriginalReadBeforeAcceptingAContinuation() {
        var work = fixture(65, "complete");
        var first = work.read(search()).path("receipt");
        String cursor = first.path("cursor").asString();
        var last = work.read(search().put("cursor", cursor)).path("receipt");
        assertThat(last.path("status").asString()).isEqualTo("complete");
        var step = JSON.createObjectNode().put("step", "check");
        step.putArray("read");
        step.putArray("presented");
        step.set("omitted", first.path("omitted"));
        step.putArray("receipts").add(last);
        var closure = JSON.createObjectNode().put("kind", "partial");
        closure.set("pin", PIN);
        closure.putArray("coverage").add(step);
        assertThat(work.verifies(closure)).isFalse();
        assertThat(cursor).doesNotContain(last.path("id").asString());
        step.putArray("receipts").add(first).add(last);
        assertThat(work.verifies(closure)).isTrue();
    }

    @Test
    void shouldRequireACompleteUnfilteredLiteralMissForTheExactClaim() {
        var work = fixture(1, "complete");
        var step = JSON.createObjectNode().put("step", "check");
        var page = work.read(search());
        var quote = JSON.createObjectNode()
                .put("source", "s0")
                .put("revision", "rev")
                .put("from", 2)
                .put("to", 2);
        step.putArray("read").add(quote.deepCopy());
        step.putArray("presented").add(quote.deepCopy());
        step.putArray("omitted");
        var closure = JSON.createObjectNode().put("kind", "checked");
        closure.set("pin", PIN);
        closure.putArray("coverage").add(step);
        var claim = closure.putArray("evidence")
                .addObject()
                .put("kind", "missing")
                .put("scope", "repository")
                .put("expected", "absent")
                .put("statement", "The repository has no literal match.");
        claim.putArray("quotes").add(quote.put("quote", "a.repeat(2);"));
        for (var query : List.of(
                search().put("pattern", "absent"),
                search().put("pattern", "absent").put("glob", "**/*.java"),
                search().put("pattern", "absent").put("mode", "regex"),
                search().put("pattern", "different"),
                search())) {
            var receipt = work.read(query).path("receipt");
            step.putArray("receipts").add(page.path("receipt")).add(receipt);
            claim.set("search", receipt);
            assertThat(work.verifies(closure)).isEqualTo(query.equals(search().put("pattern", "absent")));
        }
    }

    @Test
    void shouldKeepGapsWhenAnIndexIsStaleOrTheSourceIsIncomplete() {
        var work = fixture(1, "partial");
        assertThat(work.read(search().put("pattern", "none"))
                        .at("/receipt/status")
                        .asString())
                .isEqualTo("partial");
        assertThat(work.read(JSON.readTree("""
                {"op":"references","index":"old","symbol":"repeat"}
                """)).at("/receipt/status").asString())
                .isEqualTo("unsupported");
        assertThat(work.read(search().put("mode", "regex")
                                .put("pattern", "repe[a-z]+")
                                .put("glob", "**/*.java"))
                        .at("/receipt/matches")
                        .asInt())
                .isOne();
    }

    @Test
    void shouldRecheckQuotesAndCoverageWhenAccepting() {
        var work = fixture(1, "complete");
        var read = work.read(search());
        var span = Map.of("source", "s0", "revision", "rev", "from", 2, "to", 2);
        var quote = JSON.createObjectNode()
                .put("source", "s0")
                .put("revision", "rev")
                .put("from", 2)
                .put("to", 2)
                .put("quote", "a.repeat(2);");
        var coverage = Map.of(
                "step",
                "check",
                "receipts",
                List.of(read.path("receipt")),
                "read",
                List.of(span),
                "presented",
                List.of(span),
                "omitted",
                List.of());
        var claim = Map.of("kind", "observed", "quotes", List.of(quote), "statement", "The code calls repeat.");
        JsonNode closure = JSON.valueToTree(
                Map.of("kind", "checked", "pin", PIN, "coverage", List.of(coverage), "evidence", List.of(claim)));
        assertThat(work.verifies(closure)).isTrue();
        for (String pointer : List.of("/coverage/0/receipts/0", "/coverage/0/presented/0", "/evidence/0/quotes/0")) {
            JsonNode forged = closure.deepCopy();
            ((ObjectNode) forged.at(pointer)).put(pointer.endsWith("receipts/0") ? "matches" : "from", 99);
            assertThat(work.verifies(forged)).isFalse();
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
    void shouldKeepListingDiffAndHistorySeparateWhenPathsCoincide() {
        var entry = new SourceOperations.Entry(
                "c",
                "rev",
                "src/Q",
                "change",
                null,
                "base",
                null,
                List.of(),
                new SourceKind("scm.repository.tree"),
                null,
                List.of());
        var commit = new SourceOperations.Entry(
                "h",
                "older",
                "src/Q",
                "history",
                null,
                null,
                null,
                List.of(),
                new SourceKind("scm.commit"),
                null,
                List.of());
        var work = new PinnedRead(
                PIN,
                "binding",
                new SourceOperations.Snapshot(
                        "head",
                        Instant.EPOCH,
                        Instant.MAX,
                        List.of("origin"),
                        List.of(3L),
                        List.of(
                                new SourceOperations.Section("change", "complete", List.of(entry), List.of()),
                                new SourceOperations.Section("commits", "complete", List.of(commit), List.of())),
                        "proof"));
        var diff = JSON.createObjectNode().put("op", "diff").put("base", "base");
        assertThat(work.read(diff).at("/pages/0/text").asString()).isEqualTo("change");
        assertThat(work.read(diff.put("base", "different"))
                        .at("/receipt/status")
                        .asString())
                .isEqualTo("unavailable");
        assertThat(work.read(JSON.createObjectNode().put("op", "history").put("path", "src/Q"))
                        .at("/pages/0/revision")
                        .asString())
                .isEqualTo("older");
        assertThat(fixture(1, "complete")
                        .read(JSON.createObjectNode().put("op", "list").put("root", "src"))
                        .at("/pages/0/text")
                        .asString())
                .isEqualTo("src/A0.java");
    }
}
