package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.WorkTools;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class PinnedReadTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode PIN = JSON.readTree("{\"work\":\"1\",\"revision\":\"head\"}");
    private static final PersonIdentity WRITER = new PersonIdentity(8, "native-56", "team-T1");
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
                        List.of(WRITER)))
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
    void shouldKeepTheIdentityOfAWriterInTheServer() {
        for (var query : List.of(
                "{\"op\":\"source\",\"scope\":\"repository\"}",
                "{\"op\":\"range\",\"path\":\"src/A0.java\",\"from\":1,\"to\":1}",
                search().toString())) {
            var read = fixture(1, "complete").read(JSON.readTree(query));
            assertThat(read.path("pages")).isNotEmpty();
            assertThat(read.toString())
                    .doesNotContain("writers")
                    .doesNotContain(WRITER.subject())
                    .doesNotContain("team-T1");
        }
    }

    private static final class Commit implements SourceOperations.Files {
        private final Map<String, String> texts = new TreeMap<>();
        private final Map<String, String> unreadable = new HashMap<>();

        @Override
        public List<SourceOperations.TreeFile> list() {
            return texts.entrySet().stream()
                    .map(file -> new SourceOperations.TreeFile(
                            file.getKey(),
                            "blob-" + file.getKey(),
                            file.getValue().length(),
                            !file.getKey().endsWith(".png"),
                            unreadable.get(file.getKey())))
                    .toList();
        }

        @Override
        public @Nullable String text(SourceOperations.TreeFile file) {
            assertThat(unreadable).doesNotContainKey(file.path());
            return texts.get(file.path());
        }
    }

    private static PinnedRead repository(Commit commit) {
        var kind = new SourceKind("scm.repository.tree");
        var changed = new SourceOperations.Entry(
                "changed",
                "head",
                "src/Reader.java",
                "int read() {}\n",
                null,
                "base",
                null,
                List.of(),
                kind,
                null,
                List.of());
        commit.texts.put("src/Reader.java", changed.text());
        return new PinnedRead(
                PIN,
                "binding",
                new SourceOperations.Snapshot(
                        "head",
                        Instant.EPOCH,
                        Instant.MAX,
                        List.of("origin"),
                        List.of(3L),
                        List.of(new SourceOperations.Section(
                                "repository",
                                "complete",
                                List.of(changed),
                                List.of(),
                                new SourceOperations.Tree(kind, "head"))),
                        "proof"),
                1,
                tree -> commit,
                null);
    }

    @Test
    void shouldFindACallerAndATestThatTheChangeDoesNotTouch() {
        var commit = new Commit();
        commit.texts.put("src/Caller.java", "x\n".repeat(200) + "new Reader().read();\n" + "y\n".repeat(200));
        commit.texts.put("test/ReaderTest.java", "new Reader().read();\n");
        commit.texts.put("docs/logo.png", "");
        commit.unreadable.put("docs/logo.png", "binary file");
        var work = repository(commit);

        var read = work.read(search().put("pattern", "Reader().read"));

        assertThat(read.at("/receipt/status").asString()).isEqualTo("complete");
        assertThat(read.at("/receipt/total").asInt()).isEqualTo(4);
        assertThat(read.path("pages")
                        .valueStream()
                        .map(page -> page.path("path").asString()))
                .containsExactly("src/Caller.java", "test/ReaderTest.java");
        var caller = read.at("/pages/0");
        assertThat(caller.path("from").asInt()).isEqualTo(189);
        assertThat(caller.path("to").asInt()).isEqualTo(213);
        var span = JSON.createObjectNode()
                .put("source", caller.path("source").asString())
                .put("revision", "head")
                .put("from", 201)
                .put("to", 201);
        var step = JSON.createObjectNode().put("step", "check");
        step.putArray("receipts").add(read.path("receipt"));
        step.putArray("read").add(span.deepCopy());
        step.putArray("presented").add(span.deepCopy());
        step.putArray("omitted");
        var closure = JSON.createObjectNode().put("kind", "checked");
        closure.set("pin", PIN);
        closure.putArray("coverage").add(step);
        var quote = span.deepCopy().put("quote", "new Reader().read();");
        closure.putArray("evidence")
                .addObject()
                .put("kind", "observed")
                .put("statement", "The caller reads.")
                .putArray("quotes")
                .add(quote);
        var coverage = new EvidenceCoverage(work);
        assertThat(coverage.verifies(closure)).isTrue();
        assertThat(coverage.cited().values())
                .extracting(PinnedSources.Entry::path)
                .containsExactly("src/Caller.java");
        quote.put("quote", "new Writer().write();");
        assertThat(work.verifies(closure)).isFalse();
    }

    @Test
    void shouldFindEachUseOfAWholeNameInTheReviewedCommitToItsEnd() {
        var commit = new Commit();
        for (int i = 0; i < 150; i++) commit.texts.put("src/Caller%03d.java".formatted(i), "reader.read();\n");
        commit.texts.put("src/Longer.java", "reader.readAll(); unread(); read_it();\n");
        commit.texts.put("src/ZLast.java", "reader.readAll(read);\n");
        var work = repository(commit);
        var query = JSON.createObjectNode()
                .put("op", "references")
                .put("symbol", "read")
                .put("index", "head");
        var paths = new ArrayList<String>();
        for (JsonNode read = work.read(query); ; read = work.read(query)) {
            read.path("pages")
                    .valueStream()
                    .forEach(page -> paths.add(page.path("path").asString()));
            if (!read.path("receipt").has("cursor")) {
                assertThat(read.at("/receipt/status").asString()).isEqualTo("complete");
                break;
            }
            query.put("cursor", read.at("/receipt/cursor").asString());
        }
        assertThat(paths)
                .hasSize(152)
                .doesNotHaveDuplicates()
                .contains("src/Reader.java", "src/ZLast.java")
                .doesNotContain("src/Longer.java");
        query.remove("cursor");
        assertThat(work.read(query.put("index", "another commit"))
                        .at("/receipt/status")
                        .asString())
                .isEqualTo("unsupported");
    }

    @Test
    void shouldNameTheOneFileThatASearchCouldNotRead() {
        var commit = new Commit();
        commit.texts.put("data/huge.sql", "");
        commit.unreadable.put("data/huge.sql", "larger than 32 MB");
        var work = repository(commit);

        var all = work.read(search().put("pattern", "absent")).path("receipt");
        assertThat(all.path("status").asString()).isEqualTo("partial");
        assertThat(all.at("/omitted/0/source").asString()).isEqualTo("data/huge.sql: larger than 32 MB");
        assertThat(all.has("cursor")).isFalse();
        var narrow = work.read(search().put("pattern", "absent").put("glob", "src/**"))
                .path("receipt");
        assertThat(narrow.path("status").asString()).isEqualTo("complete");
        var overview = work.read(JSON.createObjectNode().put("op", "source").put("scope", "repository"));
        assertThat(overview.at("/receipt/status").asString()).isEqualTo("complete");
        assertThat(overview.at("/pages/0/text").asString()).contains("data/huge.sql", "larger than 32 MB");
    }

    @Test
    void shouldListAndSearchALargeRepositoryToItsEnd() {
        var commit = new Commit();
        for (int i = 0; i < 20_000; i++)
            commit.texts.put("module/src/main/java/org/example/feature/Type%05d.java".formatted(i), TEXT);
        var work = repository(commit);
        var query = JSON.createObjectNode().put("op", "list").put("root", ".").put("glob", "**/src/main/**/*.java");
        long paths = 0;
        for (JsonNode read = work.read(query); ; read = work.read(query)) {
            paths += read.path("pages")
                    .valueStream()
                    .mapToLong(page -> page.path("text").asString().lines().count())
                    .sum();
            if (!read.path("receipt").has("cursor")) {
                assertThat(read.at("/receipt/status").asString()).isEqualTo("complete");
                break;
            }
            query.put("cursor", read.at("/receipt/cursor").asString());
        }
        assertThat(paths).isEqualTo(20_000);
        var first = work.read(search()).path("receipt");
        assertThat(first.path("matches").asInt()).isEqualTo(64);
        var next = work.read(search().put("cursor", first.path("cursor").asString()));
        assertThat(next.at("/pages/0/path").asString()).endsWith("Type00064.java");
        assertThat(work.read(search().put("mode", "regex").put("pattern", "^absent.*$"))
                        .at("/receipt/status")
                        .asString())
                .isEqualTo("complete");
    }

    @Test
    void shouldNameEachGapOfAPartialSection() {
        var section = new SourceOperations.Section(
                "discussion", "partial", List.of(), List.of("2 comments that Hephaestus may not read"));
        var work = new PinnedRead(
                PIN,
                "binding",
                new SourceOperations.Snapshot(
                        "head", Instant.EPOCH, Instant.MAX, List.of("origin"), List.of(3L), List.of(section), "proof"));
        var receipt = work.read(JSON.createObjectNode().put("op", "source").put("scope", "discussion"))
                .path("receipt");
        assertThat(receipt.path("omitted")).hasSize(1);
        assertThat(receipt.at("/omitted/0/source").asString()).isEqualTo("2 comments that Hephaestus may not read");
        assertThat(receipt.at("/omitted/0/reason").asString()).isEqualTo("INCOMPLETE");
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

    /** Every answer from the first to the one without a cursor. */
    private static List<JsonNode> toTheEnd(PinnedRead work, ObjectNode query) {
        var answers = new ArrayList<JsonNode>();
        for (JsonNode read = work.read(query); ; read = work.read(query)) {
            answers.add(read);
            if (!read.path("receipt").has("cursor")) return answers;
            assertThat(answers).hasSizeLessThan(100);
            query.put("cursor", read.at("/receipt/cursor").asString());
        }
    }

    private static List<JsonNode> pages(List<JsonNode> answers) {
        return answers.stream()
                .flatMap(answer -> answer.path("pages").valueStream())
                .toList();
    }

    private static String status(List<JsonNode> answers) {
        return answers.getLast().at("/receipt/status").asString();
    }

    @Test
    void shouldReadATextLongerThanOneAnswerToItsEnd() {
        var text = "repeat".repeat(50_000);
        var answers = toTheEnd(fixture(130, "complete", text), search());

        assertThat(status(answers)).isEqualTo("complete");
        assertThat(pages(answers).stream()
                        .filter(page -> page.path("source").asString().equals("s0"))
                        .map(page -> page.path("text").asString())
                        .collect(Collectors.joining()))
                .isEqualTo(text);
        assertThat(pages(answers))
                .extracting(page -> page.path("source").asString())
                .contains("s129");
        assertThat(pages(answers))
                .extracting(page -> page.path("id").asString())
                .doesNotHaveDuplicates();
    }

    @Test
    void shouldKeepTheNameOfATextThatNeedsTooManyStepsAndStillReturnLaterMatches() {
        var work = fixture(130, "complete", "a".repeat(20_000));
        var answers = toTheEnd(work, search().put("mode", "regex").put("pattern", "a*a*a*repeat"));

        assertThat(answers.getFirst().at("/receipt/omitted/0/source").asString())
                .isEqualTo("src/A0.java: the pattern needs too many steps");
        assertThat(pages(answers)).hasSize(129);
        assertThat(status(answers)).isEqualTo("partial");
    }

    @Test
    void shouldReturnEachMatchAndEachLineOfALargeFile() {
        var commit = new Commit();
        var lines = IntStream.range(0, 6000)
                .mapToObj(i -> (i % 100 == 0 ? "repeat " : "other ") + i + "x".repeat(200))
                .toList();
        commit.texts.put("src/Large.java", String.join("\n", lines));
        var work = repository(commit);

        var found = toTheEnd(work, search());
        assertThat(status(found)).isEqualTo("complete");
        assertThat(pages(found).stream()
                        .flatMap(page -> page.path("text").asString().lines())
                        .filter(line -> line.startsWith("repeat")))
                .hasSize(60);

        var range = toTheEnd(
                work,
                JSON.createObjectNode()
                        .put("op", "range")
                        .put("path", "src/Large.java")
                        .put("from", 1001)
                        .put("to", 3000));
        assertThat(range).hasSizeGreaterThan(1);
        assertThat(status(range)).isEqualTo("complete");
        assertThat(pages(range).stream()
                        .flatMap(page -> page.path("text").asString().lines()))
                .containsExactlyElementsOf(lines.subList(1000, 3000));
        assertThat(pages(range))
                .allSatisfy(page -> assertThat(page.path("text").asString())
                        .startsWith(lines.get(page.path("from").asInt() - 1)));
    }

    @Test
    void shouldNameEveryFileThatASearchCouldNotRead() {
        var commit = new Commit();
        for (int i = 0; i < 120; i++) {
            commit.texts.put("data/huge%03d.sql".formatted(i), "");
            commit.unreadable.put("data/huge%03d.sql".formatted(i), "larger than 32 MB");
        }
        var answers = toTheEnd(repository(commit), search());

        assertThat(status(answers)).isEqualTo("partial");
        assertThat(answers.stream()
                        .flatMap(answer -> answer.at("/receipt/omitted").valueStream())
                        .map(gap -> gap.path("source").asString(""))
                        .filter(name -> name.startsWith("data/huge"))
                        .distinct())
                .hasSize(120);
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
                "item/commits/older.json",
                "{\"files\":[{\"path\":\"src/New\",\"oldPath\":\"src/Q\"}]}",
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
        assertThat(work.read(JSON.createObjectNode().put("op", "history").put("path", "src/Other"))
                        .at("/receipt/matches")
                        .asInt())
                .isZero();
        assertThat(fixture(1, "complete")
                        .read(JSON.createObjectNode().put("op", "list").put("root", "src"))
                        .at("/pages/0/text")
                        .asString())
                .isEqualTo("src/A0.java");
    }

    @Test
    void replaysTheAuthorizedBytesAndRequiresTheExactRelationForAnAbsence() {
        var work = fixture(0, "complete");
        var opened = JSON.readTree("""
                {"state":"opened","item":"1","part":"record","version":"head",
                "content":[{"kind":"text","place":"body","content":"the exact text"}]}
                """);
        var absent = JSON.readTree("""
                {"state":"candidates","items":[],"completeAt":"head"}
                """);
        var open = PartReceipt.query(
                "open", JSON.createObjectNode().put("item", "1").put("part", "record"));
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
                .put("scope", "record")
                .put("expected", "issue reference");
        claim.putArray("quotes").add(quote);
        var input =
                JSON.createObjectNode().put("item", "1").put("part", "record").put("relation", "issues");
        for (var args : List.of(
                input.deepCopy().put("item", "2"),
                input.deepCopy().put("incoming", true),
                input.deepCopy().put("member", "subpart"),
                input.deepCopy().put("relation", "comments"),
                input)) {
            var follow = PartReceipt.query("follow", args);
            var receipt = PartReceipt.answer(work, follow, absent).required("receipt");
            step.putArray("receipts").add(result.required("receipt")).add(receipt);
            claim.set("search", receipt);
            var check = new EvidenceCoverage(
                    work,
                    q -> new WorkTools.Answer(
                            PartReceipt.answer(work, q, q.equals(open) ? opened : absent),
                            q.equals(open) ? List.of(WRITER) : List.of()));
            assertThat(check.verifies(closure)).isEqualTo(args.equals(input));
            if (args.equals(input))
                assertThat(Objects.requireNonNull(check.cited()
                                        .get(page.required("source").asString()))
                                .writers())
                        .containsExactly(WRITER);
        }
        quote.put("quote", "never read");
        assertThat(new EvidenceCoverage(
                                work,
                                q -> new WorkTools.Answer(
                                        PartReceipt.answer(work, q, q.equals(open) ? opened : absent),
                                        q.equals(open) ? List.of(WRITER) : List.of()))
                        .verifies(closure))
                .isFalse();
    }
}
