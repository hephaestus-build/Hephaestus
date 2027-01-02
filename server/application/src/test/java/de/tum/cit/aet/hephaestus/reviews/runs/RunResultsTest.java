package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderPeople;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Address;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Maker;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Searched;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.VerifiedResult;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingAnnouncements;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Left;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.About;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Ada can be reviewed. Ben was removed while the run worked. Cem chose no reviews. Each wrote one comment. */
class RunResultsTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final long ITEM = 44;
    private static final long CONNECTION = 9;
    private static final long LINKED = 10;
    private static final long CEM = 3;
    private static final Map<String, PersonIdentity> WRITERS =
            Map.of("ada", person("ada"), "ben", person("ben"), "cem", person("cem"));
    private static final JsonMapper JSON = new JsonMapper();

    private static final String CLARITY = """
        {"key":"clarity","subject":"comment","form":"RUBRIC",
         "responsible":{"scope":"SUBJECT","role":"author"},"options":[{"key":"unclear"},{"key":"clear"}]}
        """;

    private final RunQuestions questions = mock();
    private final ReviewAdmission admission = mock();
    private final RunOutcomes outcomes = mock();
    private final ItemIndexService items = mock();
    private final AccountIdentityQuery accounts = mock();
    private final ProviderPeople people = mock();
    private final Removals removals = mock();
    private final CriterionProblems problems = mock();
    private final FindingAnnouncements findings = mock();
    private final UUID reviewId = UUID.randomUUID();
    private final Review review = mock();
    private final ReviewRun run = mock();
    private final ItemRef item = mock();
    private final RunResults results = new RunResults(
            questions,
            admission,
            outcomes,
            items,
            accounts,
            people,
            removals,
            problems,
            findings,
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final RunAuthority.Locked locked = new RunAuthority.Locked(
            review,
            run,
            new ItemRef(7, ITEM, new ItemKind("github.pull_request"), null),
            Set.of(),
            List.of(),
            List.of(),
            Map.of(),
            Set.of(),
            person -> person == CEM);

    private static PersonIdentity person(String name) {
        return new PersonIdentity(1, name, null);
    }

    @BeforeEach
    void three() {
        when(review.getWorkspaceId()).thenReturn(7L);
        when(review.getId()).thenReturn(reviewId);
        when(review.getItemId()).thenReturn(ITEM);
        when(review.getItemVersion()).thenReturn("v1");
        when(review.getOrderedAt()).thenReturn(NOW);
        when(review.getStatus()).thenReturn(ReviewStatus.RUNNING);
        when(run.getRunId()).thenReturn(UUID.randomUUID());
        when(run.getVersion()).thenReturn(JSON.readTree("{\"id\":\"5\",\"workflow\":\"review-comments\"}"));
        when(item.itemId()).thenReturn(ITEM);
        when(items.lock(7, ITEM)).thenReturn(item);
        when(accounts.resolveHolderAccountId(anyLong(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(accounts.resolveHolderAccountId(1L, "cem", "")).thenReturn(Optional.of(CEM));
        when(removals.isRemoved(1, "ben", null)).thenReturn(true);
        when(people.idOf(person("ada"))).thenReturn(11L);
        when(questions.of(run)).thenReturn(Optional.of(criterion(CLARITY)));
    }

    private static Criteria.Questions criterion(String words) {
        return new Criteria.Questions(
                JSON.readTree("[{\"partType\":\"comment\",\"required\":true}]"),
                List.of(new Criteria.Criterion(1, 2, JSON.readTree(words), JSON.createArrayNode())));
    }

    private static VerifiedResult proof() {
        return proof(Map.of());
    }

    private static VerifiedResult proof(Map<String, Set<PersonIdentity>> holders) {
        var cited = new HashMap<String, PinnedSources.Entry>();
        var addresses = new HashMap<String, Address>();
        var makers = new HashMap<PinnedEvidence.Place, Maker>();
        var digests = new HashMap<Spot, String>();
        WRITERS.forEach((name, writer) -> {
            var text = "Fix this, says " + name + ".";
            cited.put(
                    name,
                    new PinnedSources.Entry(
                            name,
                            "r",
                            "body",
                            text,
                            null,
                            null,
                            null,
                            List.of(),
                            new SourceKind("scm.pull-request.comments"),
                            null,
                            List.of(writer)));
            addresses.put(name, new Address(ITEM, CONNECTION, "v1", "comment", name));
            makers.put(new PinnedEvidence.Place("comment", name, "v1"), new Maker(writer, NOW));
            digests.put(new Spot(ITEM, "comment", name), CanonicalDigest.sha256Hex(text));
        });
        return new VerifiedResult(
                CONNECTION,
                cited,
                addresses,
                Map.of("own", new Searched(ITEM, CONNECTION, "v1"), "linked", new Searched(45, LINKED, "w7")),
                makers,
                holders,
                Map.of("comment", makers.keySet()),
                Set.of("comment"),
                digests);
    }

    private static ObjectNode subject(String name) {
        return JSON.createObjectNode()
                .put("partType", "comment")
                .put("partKey", name)
                .put("version", "v1");
    }

    private static JsonNode quote(String name) {
        return JSON.createObjectNode()
                .put("source", name)
                .put("revision", "r")
                .put("from", 1)
                .put("to", 1)
                .put("quote", "Fix this, says " + name + ".");
    }

    /** Each comment is unclear, for a reason of its own that also quotes the comment of Ben. */
    private static ObjectNode said() {
        var body = JSON.createObjectNode();
        ArrayNode answers = body.putArray("checks");
        ArrayNode findings = body.putArray("findings");
        int n = 0;
        for (var name : List.of("ada", "ben", "cem")) {
            n++;
            var answer = answers.addObject()
                    .put("n", n)
                    .put("criterion", "clarity")
                    .put("status", "ANSWERED")
                    .put("answer", "unclear")
                    .put("explanation", "It does not say what to change.");
            answer.set("subject", subject(name));
            answer.putArray("quotes").add(quote(name));
            answer.putArray("outputs");
            answer.putArray("findings").add(n);
            var finding = findings.addObject()
                    .put("n", n)
                    .put("kind", "NEGATIVE")
                    .put("state", "ACTIVE")
                    .put("statement", "It does not say what to change.")
                    .put("severity", "MINOR")
                    .put("explanation", "The reader has to guess.");
            finding.set("subject", subject(name));
            finding.putArray("quotes").add(quote(name)).add(quote("ben"));
        }
        var scope =
                body.putArray("scopes").addObject().put("criterion", "clarity").put("complete", true);
        scope.putArray("notChecked");
        return body;
    }

    private RunAnswers admitted(JsonNode body) {
        results.admit(locked, body, proof());
        var answers = ArgumentCaptor.forClass(RunAnswers.class);
        verify(admission).admit(any(), answers.capture(), eq(NOW));
        return answers.getValue();
    }

    @Test
    void shouldTellNobodyWhatATrialFound() {
        when(review.isTrial()).thenReturn(true);
        admitted(said());
        verifyNoInteractions(findings);
    }

    @Test
    void shouldStoreNothingAboutAPersonWhoWasRemovedOrChoseNoReviews() {
        var answers = admitted(said());
        verify(problems).announce(7, reviewId, NOW);
        verify(people, never()).idOf(person("ben"));
        verify(people, never()).idOf(person("cem"));
        verify(findings).admitted(any(), any(), eq(NOW));
        assertThat(answers.answers()).singleElement().satisfies(one -> {
            assertThat(one.place()).isEqualTo(new Place("comment", "ada"));
            assertThat(one.people()).containsExactly(11L);
            assertThat(one.claims()).containsExactly(1);
        });
        assertThat(answers.coverage()).singleElement().satisfies(one -> {
            assertThat(one.complete()).isTrue();
            assertThat(one.places()).hasSize(3);
            assertThat(one.left())
                    .containsExactlyInAnyOrder(
                            new Left(new Place("comment", "ben"), Gap.WITHHELD),
                            new Left(new Place("comment", "cem"), Gap.WITHHELD));
        });
    }

    /** The people who are told what a question without a responsible role found. */
    private List<About> unnamed(Map<String, Set<PersonIdentity>> holders) {
        clearInvocations(findings);
        results.admit(locked, said(), proof(holders));
        ArgumentCaptor<List<About>> told = ArgumentCaptor.captor();
        verify(findings).admitted(any(), told.capture(), eq(NOW));
        return told.getValue();
    }

    @Test
    void shouldTellTheAuthorOrWhoAskedWhenAQuestionHoldsNobodyResponsible() {
        when(accounts.resolveAccountId(1L, "ada", null)).thenReturn(Optional.of(1L));
        when(accounts.resolveAccountId(1L, "cem", null)).thenReturn(Optional.of(CEM));
        when(review.getRequestedById()).thenReturn(5L);

        assertThat(unnamed(Map.of("author", Set.of(person("ada")), "merged_by", Set.of(person("dan")))))
                .containsExactly(new About(1, true));
        assertThat(unnamed(Map.of("merged_by", Set.of(person("dan"))))).containsExactly(new About(5, false));
        // Cem chose no reviews. That Cem is the author is no reason to tell somebody else.
        assertThat(unnamed(Map.of("author", Set.of(person("cem"))))).isEmpty();

        when(review.getRequestedById()).thenReturn(null);
        assertThat(unnamed(Map.of())).isEmpty();
    }

    /** The answer about the comment of Ada, when the work is the one of the person who merged. */
    private RunAnswers aboutWhoMerged(Map<String, Set<PersonIdentity>> holders) {
        when(questions.of(run))
                .thenReturn(Optional.of(criterion(CLARITY.replace(
                        "\"scope\":\"SUBJECT\",\"role\":\"author\"", "\"scope\":\"ITEM\",\"role\":\"merged_by\""))));
        results.admit(locked, said(), proof(holders));
        var answers = ArgumentCaptor.forClass(RunAnswers.class);
        verify(admission).admit(any(), answers.capture(), eq(NOW));
        return answers.getValue();
    }

    @Test
    void shouldCountAnAnswerForThePersonWhoHoldsTheRoleOfTheItemAndNotForTheWriter() {
        when(people.idOf(person("dan"))).thenReturn(14L);
        var answers = aboutWhoMerged(Map.of("author", Set.of(person("ada")), "merged_by", Set.of(person("dan"))));
        assertThat(answers.answers())
                .singleElement()
                .satisfies(one -> assertThat(one.people()).containsExactly(14L));
    }

    @Test
    void shouldCountAnAnswerForNobodyWhenTheToolDoesNotSayWhoHoldsTheRole() {
        assertThat(aboutWhoMerged(Map.of("author", Set.of(person("ada")))).answers())
                .singleElement()
                .satisfies(one -> assertThat(one.people()).isEmpty());
    }

    @Test
    void shouldStoreNothingWhenThePersonWhoHoldsTheRoleChoseNoReviews() {
        var answers = aboutWhoMerged(Map.of("merged_by", Set.of(person("cem"))));
        assertThat(answers.answers()).isEmpty();
        assertThat(answers.claims()).isEmpty();
        assertThat(answers.coverage())
                .singleElement()
                .satisfies(one -> assertThat(one.left())
                        .extracting(Left::reason)
                        .containsExactly(Gap.WITHHELD, Gap.WITHHELD, Gap.WITHHELD));
    }

    @Test
    void shouldKeepThePlaceAndNotTheWordsOfARemovedPersonWhoIsQuoted() {
        assertThat(admitted(said()).claims()).singleElement().satisfies(claim -> {
            assertThat(claim.evidence())
                    .extracting(
                            one -> one.partKey() + " " + one.quote() + " " + one.people() + " " + one.connectionId())
                    .containsExactly("ada Fix this, says ada. [11] 9", "ben null [] 9");
            assertThat(claim.evidence())
                    .allSatisfy(one -> assertThat(one.sourceDigest()).isNotNull());
        });
    }

    @Test
    void shouldPlaceAFindingAtTheCommentThatItIsAboutWhateverItQuotes() {
        var body = said();
        var finding = (ObjectNode) body.at("/findings/0");
        // Cem chose no reviews, so nothing may point at the comment of Cem as the problem.
        finding.putArray("quotes").add(quote("cem")).add(quote("ada"));
        assertThat(places(body)).containsExactly("comment cem false", "comment ada true");
        finding.putArray("quotes").add(quote("cem"));
        assertThat(places(body)).containsExactly("comment ada true", "comment cem false");
        finding.putObject("subject").put("id", "item").put("version", "v1");
        assertThat(places(body)).containsExactly("comment cem false");
    }

    private List<String> places(JsonNode body) {
        clearInvocations(admission);
        return admitted(body).claims().getFirst().evidence().stream()
                .map(one -> one.partType() + " " + one.partKey() + " " + one.subject())
                .toList();
    }

    @Test
    void shouldStoreTheItemAndTheVersionThatEachSearchLookedAt() {
        var body = said();
        var finding = (ObjectNode) body.at("/findings/0");
        finding.putArray("quotes");
        var searched = finding.putArray("searched");
        for (var id : List.of("own", "linked")) searched.add(JSON.readTree("""
                    {"id":"%s","scanned":4,"query":{"op":"search","item":"item:45:x","partType":"changed_file","text":"retry"}}
                    """.formatted(id)));
        assertThat(admitted(body).claims().getFirst().evidence())
                .extracting(one -> "%s %d through %d %s %s"
                        .formatted(one.kind(), one.itemId(), one.connectionId(), one.version(), one.searchText()))
                .containsExactly(
                        "LOCATION 44 through 9 v1 null",
                        "SEARCH 44 through 9 v1 retry",
                        "SEARCH 45 through 10 w7 retry");
        searched.add(searched.path(0).deepCopy());
        ((ObjectNode) searched.path(2)).put("id", "unread");
        assertThatIllegalArgumentException().isThrownBy(() -> results.admit(locked, body, proof()));
    }

    @Test
    void shouldAnswerOnceForEachRequirementWithItsExactWords() {
        when(questions.of(run)).thenReturn(Optional.of(criterion("""
                {"key":"clarity","requirement":"acceptance_criterion","form":"DECISION","options":[
                   {"key":"met"},{"key":"not_met"}]}
                """)));
        var body = said();
        var answers = (ArrayNode) body.path("checks");
        answers.remove(2);
        for (int number = 0; number < 2; number++) {
            var one = (ObjectNode) answers.path(number);
            one.putObject("subject").put("id", "item").put("version", "v1");
            one.put("answer", "met").putArray("findings");
            one.set("requirement", quote(number == 0 ? "ada" : "ben"));
        }
        var stored = admitted(body).answers();
        // The writer of the second sentence was removed, so its words go and the answer stays.
        assertThat(stored)
                .extracting(one -> given(one.requirement()).said().quote())
                .containsExactly("Fix this, says ada.", null);
        assertThat(stored)
                .allSatisfy(one -> assertThat(given(one.requirement()).key()).hasSize(64));
        ((ObjectNode) answers.path(1)).set("requirement", quote("ada"));
        assertThatIllegalArgumentException().isThrownBy(() -> results.admit(locked, body, proof()));
    }

    private static <T> T given(@Nullable T value) {
        return Objects.requireNonNull(value);
    }

    @Test
    void shouldLeaveTheWorkflowOpenOnlyWhenItRequiresTheWholeList() {
        var body = said();
        ((ObjectNode) body.at("/scopes/0")).put("complete", false);
        for (var list : List.of("checks", "findings")) {
            ((ArrayNode) body.path(list)).remove(2);
            ((ArrayNode) body.path(list)).remove(1);
        }
        assertThat(gapOf(body)).isEqualTo("INCOMPLETE");
        when(questions.of(run))
                .thenReturn(Optional.of(new Criteria.Questions(
                        JSON.readTree("[{\"partType\":\"comment\",\"required\":false}]"),
                        criterion(CLARITY).all())));
        assertThat(gapOf(body)).isNull();
    }

    @Test
    void shouldNotCallAWorkflowAnsweredWhenItsRunFailedBeforeItsFirstAnswer() {
        var body = said();
        for (var list : List.of("checks", "findings")) ((ArrayNode) body.path(list)).removeAll();
        var scope = ((ObjectNode) body.at("/scopes/0")).put("complete", false);
        ((ArrayNode) scope.path("notChecked")).addObject().put("reason", "WORKFLOW_FAILED");
        results.admit(locked, body, proof());
        verify(outcomes).unanswered(locked, "WORKFLOW_FAILED");
        verify(outcomes, never()).answered(any(), any());

        // What a run answered before it failed stays an answer, with the reason why there is no more.
        var some = said();
        for (var list : List.of("checks", "findings")) {
            ((ArrayNode) some.path(list)).remove(2);
            ((ArrayNode) some.path(list)).remove(1);
        }
        var rest = ((ObjectNode) some.at("/scopes/0")).put("complete", false);
        ((ArrayNode) rest.path("notChecked")).addObject().put("reason", "WORKFLOW_FAILED");
        assertThat(gapOf(some)).isEqualTo("WORKFLOW_FAILED");
    }

    private @Nullable String gapOf(JsonNode body) {
        clearInvocations(outcomes);
        results.admit(locked, body, proof());
        ArgumentCaptor<@Nullable String> gap = ArgumentCaptor.captor();
        verify(outcomes).answered(eq(locked), gap.capture());
        return gap.getValue();
    }

    @Test
    void shouldAnswerAboutAPartThatWasReadAlsoWhenAnotherOneOfTheListWasNot() {
        var all = proof();
        var digests = new HashMap<>(all.digests());
        digests.keySet().removeIf(one -> "cem".equals(one.member()));
        var partly = new VerifiedResult(
                all.connection(),
                all.cited(),
                all.addresses(),
                all.searched(),
                all.makers(),
                all.people(),
                all.listed(),
                Set.of(),
                digests);
        // No name stops the answer about Cem before its reads are looked at.
        when(accounts.resolveHolderAccountId(1L, "cem", "")).thenReturn(Optional.empty());
        assertThatIllegalArgumentException().isThrownBy(() -> results.admit(locked, said(), partly));

        var body = said();
        ((ObjectNode) body.at("/scopes/0")).put("complete", false);
        for (var list : List.of("checks", "findings")) ((ArrayNode) body.path(list)).remove(2);
        results.admit(locked, body, partly);
        var answers = ArgumentCaptor.forClass(RunAnswers.class);
        verify(admission).admit(any(), answers.capture(), eq(NOW));
        assertThat(answers.getValue().answers())
                .singleElement()
                .satisfies(one -> assertThat(one.place()).isEqualTo(new Place("comment", "ada")));
    }

    @Test
    void shouldRefuseACompleteListingThatMissesASubject() {
        var body = said();
        ((ArrayNode) body.path("checks")).remove(0);
        assertThatIllegalArgumentException().isThrownBy(() -> results.admit(locked, body, proof()));
    }
}
