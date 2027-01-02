package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Address;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Maker;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Place;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Searched;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.VerifiedResult;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class ResultProofTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final PinnedRead WORK = new PinnedRead(
            JSON.readTree("{\"work\":\"1\",\"revision\":\"head\"}"),
            "binding",
            new SourceOperations.Snapshot(
                    "head", Instant.EPOCH, Instant.MAX, List.of("origin"), List.of(3L), List.of(), "proof"));
    private static final Place FIRST = new Place("comment", "c1", "v1");
    private static final Place SECOND = new Place("comment", "c2", "v2");

    private final Map<JsonNode, JsonNode> answers = new HashMap<>();
    private final ObjectNode step = JSON.createObjectNode().put("step", "check");
    private final ObjectNode result = JSON.createObjectNode();

    ResultProofTest() {
        for (String key : List.of("receipts", "omitted", "read", "presented")) step.putArray(key);
        result.set("pin", WORK.pin());
        result.putArray("coverage").add(step);
        for (String key : List.of("checks", "findings", "scopes")) result.putArray(key);
    }

    /** What the run read: the answer of the tool, its receipt and each page that a model saw. */
    private JsonNode read(String op, String query, String answer) {
        var asked = PartReceipt.query(op, JSON.readTree(query));
        answers.put(asked, JSON.readTree(answer));
        var read = PartReceipt.answer(WORK, asked, answers.get(asked));
        var receipt = read.required("receipt");
        step.withArray("receipts").add(receipt);
        receipt.required("omitted").forEach(step.withArray("omitted")::add);
        for (var page : read.required("pages"))
            for (String key : List.of("read", "presented")) step.withArray(key).add(span(page));
        return read;
    }

    private static ObjectNode span(JsonNode page) {
        var span = JSON.createObjectNode();
        for (String key : List.of("source", "revision", "from", "to")) span.set(key, page.required(key));
        return span;
    }

    private JsonNode discussion(String gap) {
        read("search", "{\"item\":\"1\",\"partType\":\"comment\",\"text\":\"\"}", """
                {"state":"candidates","completeAt":"head","items":[
                {"item":"1","partType":"comment","partKey":"c1","version":"v1"},
                {"item":"1","partType":"comment","partKey":"c2","version":"v2"}]}
                """);
        return read("open", "{\"item\":\"1\",\"partType\":\"comment\"}", """
                {"state":"opened","version":"head"%s,"content":[
                {"partType":"comment","partKey":"c1","version":"v1","format":"text","content":"Return early.",
                 "writer":{"serverId":"8","subject":"56","name":"Mara","time":"2026-03-01T10:00:00Z"}},
                {"partType":"comment","partKey":"c2","version":"v2","format":"text","content":"Fix this."}]}
                """.formatted(gap));
    }

    private static ObjectNode subject(Place place) {
        return JSON.createObjectNode()
                .put("partType", place.part())
                .put("partKey", place.member())
                .put("version", place.version());
    }

    private static ObjectNode claim(Place place) {
        var claim = JSON.createObjectNode();
        claim.set("subject", subject(place));
        claim.putArray("quotes");
        return claim;
    }

    private Optional<VerifiedResult> prove() {
        return new ResultProof(new EvidenceCoverage(
                        WORK,
                        (query, _) -> new WorkTools.Answer(
                                PartReceipt.answer(WORK, query, Objects.requireNonNull(answers.get(query))),
                                List.of(),
                                List.of(new SourceKind("work.part")),
                                Optional.empty(),
                                Optional.empty(),
                                query.path("item").asString("").matches("1|item:1:.*") ? 11L : 12L)))
                .of(result);
    }

    private boolean refuses(String list, ObjectNode claim, Consumer<ObjectNode> change) {
        var changed = claim.deepCopy();
        change.accept(changed);
        result.putArray(list).add(changed);
        boolean refused = prove().isEmpty();
        result.putArray(list);
        return refused;
    }

    @Test
    void shouldNameWhoHoldsARoleOfTheItemAndNotOfALinkedOne() {
        read("open", "{\"item\":\"1\"}", """
                {"state":"opened","version":"head","content":[],"people":[
                {"role":"author","serverId":"8","subject":"56","name":"Mara"},
                {"role":"reviewer","serverId":"8","subject":"57","name":"Ola"},
                {"role":"reviewer","serverId":"9","subject":"U1","teamId":"T1","name":"Pia"}]}
                """);
        read("open", "{\"item\":\"7\"}", """
                {"state":"opened","version":"issue-4","content":[],"people":[
                {"role":"merged_by","serverId":"8","subject":"58","name":"Rui"}]}
                """);
        assertThat(prove().orElseThrow().people())
                .containsOnly(
                        Map.entry("author", Set.of(new PersonIdentity(8, "56", null))),
                        Map.entry(
                                "reviewer",
                                Set.of(new PersonIdentity(8, "57", null), new PersonIdentity(9, "U1", "T1"))));
    }

    @Test
    void shouldNameTheSubjectsTheirMakersAndTheItemOfEachSourceWhenTheRunReadThem() {
        var pages = discussion("").required("pages");
        var linked = read("open", "{\"item\":\"7\",\"partType\":\"text\"}", """
                {"state":"opened","version":"issue-4","content":[
                {"partType":"text","partKey":"text","version":"issue-4","format":"text","content":"Say why."}]}
                """).at("/pages/0");
        var elsewhere = read(
                        "search",
                        "{\"item\":\"item:7:%s\",\"partType\":\"comment\",\"text\":\"why\"}".formatted("0".repeat(64)),
                        """
                {"state":"candidates","completeAt":"issue-5","items":[]}
                """)
                .at("/receipt/id")
                .asString();
        var claim = claim(SECOND);
        claim.withArray("quotes").add(span(pages.get(1)).put("quote", "Fix this."));
        claim.withArray("quotes").add(span(linked).put("quote", "Say why."));
        result.withArray("checks").add(claim);

        var proof = prove().orElseThrow();

        assertThat(proof.listed()).containsExactly(Map.entry("comment", Set.of(FIRST, SECOND)));
        assertThat(proof.read()).contains("comment");
        // The second comment names no writer, so nobody is named for it.
        assertThat(proof.makers())
                .containsExactly(Map.entry(
                        FIRST, new Maker(new PersonIdentity(8, "56", null), Instant.parse("2026-03-01T10:00:00Z"))));
        assertThat(proof.cited()).hasSize(2);
        assertThat(proof.connection()).isEqualTo(11L);
        assertThat(proof.addresses())
                .containsEntry(pages.at("/1/source").asString(), new Address(1, 11L, "head", "comment", "c2"))
                .containsEntry(linked.required("source").asString(), new Address(7, 12L, "issue-4", "text", null));
        assertThat(proof.searched())
                .containsEntry(elsewhere, new Searched(7, 12L, "issue-5"))
                .containsValue(new Searched(1, 11L, "head"));
    }

    @Test
    void shouldRefuseASubjectOrAQuoteThatTheRunDidNotRead() {
        var page = discussion("").at("/pages/1");
        var valid = claim(SECOND);
        valid.withArray("quotes").add(span(page).put("quote", "Fix this."));
        for (String list : List.of("checks", "findings")) {
            assertThat(refuses(list, valid, _ -> {})).isFalse();
            assertThat(refuses(list, valid, claim -> claim.withObject("subject").put("partKey", "c3")))
                    .isTrue();
            assertThat(refuses(list, valid, claim -> claim.withObject("subject").put("version", "v1")))
                    .isTrue();
            assertThat(refuses(
                            list,
                            valid,
                            claim -> claim.withArray("quotes")
                                    .addObject()
                                    .setAll(span(page).put("quote", "Fix that."))))
                    .isTrue();
        }
        var scope = JSON.createObjectNode();
        scope.putArray("notChecked").addObject().set("subject", subject(new Place("comment", "c3", "v3")));
        assertThat(refuses("scopes", scope, _ -> {})).isTrue();
    }

    @Test
    void shouldCountASearchOnlyWithASourceThatTheRunReadToItsEnd() {
        var whole = discussion("");
        var partial = read("open", "{\"item\":\"1\",\"partType\":\"changed_file\"}", """
                {"state":"opened","version":"head","cursor":"1","gap":"incomplete","content":[
                {"partType":"changed_file","partKey":"a.ts","version":"head","format":"code","content":"let a;"}]}
                """);
        var claim = claim(SECOND);
        claim.putArray("searched").add(whole.required("receipt"));
        for (String list : List.of("checks", "findings")) {
            assertThat(refuses(list, claim, _ -> {})).isFalse();
            assertThat(refuses(list, claim, one -> one.putArray("searched").add(partial.required("receipt"))))
                    .isTrue();
            assertThat(refuses(
                            list,
                            claim,
                            one -> one.withArray("searched")
                                    .addObject()
                                    .put("id", "invented")
                                    .put("status", "complete")))
                    .isTrue();
        }
    }

    @Test
    void shouldCountASearchForWordsOnlyWhenItFoundNone() {
        discussion("");
        var search = "{\"item\":\"1\",\"partType\":\"comment\",\"text\":\"%s\"}";
        var none = read("search", search.formatted("why"), """
                {"state":"candidates","completeAt":"head","items":[]}
                """);
        var one = read("search", search.formatted("early"), """
                {"state":"candidates","completeAt":"head","items":[
                {"item":"1","partType":"comment","partKey":"c1","version":"v1"}]}
                """);
        var claim = claim(SECOND);
        claim.putArray("searched").add(none.required("receipt"));
        for (String list : List.of("checks", "findings")) {
            assertThat(refuses(list, claim, _ -> {})).isFalse();
            assertThat(refuses(list, claim, both -> both.withArray("searched").add(one.required("receipt"))))
                    .isTrue();
        }
    }

    /** The sentence that an answer is measured against can stand in another item than its evidence. */
    @Test
    void shouldCiteTheRequirementOfAnAnswerAndRefuseOneThatNobodyWasShown() {
        var shown = discussion("").at("/pages/1");
        var issue = read("open", "{\"item\":\"7\",\"partType\":\"text\"}", """
                {"state":"opened","version":"issue-4","content":[
                {"partType":"text","partKey":"body","version":"issue-4","format":"text","content":"Encrypt backups.\\nKeep them a year."}]}
                """).at("/pages/0");
        step.withArray("presented").removeIf(span -> span.path("source").equals(issue.path("source")));
        step.withArray("presented").add(span(issue).put("to", 1));
        var claim = claim(SECOND);
        claim.withArray("quotes").add(span(shown).put("quote", "Fix this."));
        claim.set("requirement", span(issue).put("to", 1).put("quote", "Encrypt backups."));

        assertThat(refuses(
                        "checks",
                        claim,
                        other -> other.set(
                                "requirement", span(issue).put("from", 2).put("quote", "Keep them a year."))))
                .isTrue();
        result.withArray("checks").add(claim);
        assertThat(prove().orElseThrow().cited())
                .containsKey(issue.required("source").asString());
    }

    /** A listing names the item together with its connection, and the run opens each file under that name. */
    @Test
    void shouldKnowTheItemWhenTheRunOpensAFileByTheNameFromTheListing() {
        var name = "item:1:" + "0".repeat(64);
        read("search", "{\"item\":\"1\",\"partType\":\"changed_file\",\"text\":\"\"}", """
                {"state":"candidates","completeAt":"abc","items":[
                {"item":"%s","partType":"changed_file","partKey":"a.ts","version":"abc"}]}
                """.formatted(name));
        var page = read(
                        "open",
                        "{\"item\":\"%s\",\"partType\":\"changed_file\",\"partKey\":\"a.ts\",\"version\":\"abc\"}"
                                .formatted(name),
                        """
                {"state":"opened","item":"%s","partType":"changed_file","partKey":"a.ts","version":"abc","content":[
                {"partType":"changed_file","partKey":"a.ts","version":"abc","format":"code","content":"let a;"}]}
                """.formatted(name))
                .at("/pages/0");

        var proof = prove().orElseThrow();

        assertThat(proof.read()).containsExactly("changed_file");
        assertThat(proof.addresses())
                .containsExactly(Map.entry(
                        page.required("source").asString(), new Address(1, 11L, "head", "changed_file", "a.ts")));
        assertThat(proof.digests()).containsOnlyKeys(new Spot(1, "changed_file", "a.ts"));
    }

    /** A listing alone reads nothing. */
    @Test
    void shouldNotCountAPartAsReadWhenItsMembersWereOnlyListed() {
        discussion(",\"cursor\":\"1\",\"gap\":\"incomplete\"");
        var proof = prove().orElseThrow();
        assertThat(proof.listed()).containsKey("comment");
        assertThat(proof.read()).isEmpty();
    }

    /** A correction stands while the digest is the same, so only the text may change it. */
    @Test
    void shouldGiveTheSameTextTheSameDigestHoweverTheRunReadIt() {
        var place = new Spot(1, "comment", "c1");
        discussion("");
        var digests = prove().orElseThrow().digests();
        assertThat(digests).containsOnlyKeys(place, new Spot(1, "comment", "c2"));
        assertThat(opened("", "Return early.")).containsEntry(place, digests.get(place));
        assertThat(opened("", "Return late.").get(place)).isNotNull().isNotEqualTo(digests.get(place));
        assertThat(opened(",\"cursor\":\"1\",\"gap\":\"incomplete\"", "Return early."))
                .isEmpty();
    }

    /** The digests of a run that opened only the first comment. */
    private static Map<Spot, String> opened(String gap, String text) {
        var run = new ResultProofTest();
        run.read(
                "open",
                "{\"item\":\"1\",\"partType\":\"comment\",\"partKey\":\"c1\",\"version\":\"v1\"}",
                """
                {"state":"opened","item":"1","partType":"comment","partKey":"c1","version":"v1"%s,"content":[
                {"partType":"comment","partKey":"c1","version":"v1","format":"text","content":"%s"}]}
                """.formatted(gap, text));
        return run.prove().orElseThrow().digests();
    }
}
