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
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderPeople;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Address;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Maker;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.VerifiedResult;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.learning.version.Criteria;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Left;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CriterionProblems;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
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
import java.util.function.Function;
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
    private static final long CEM = 3;
    private static final Map<String, PersonIdentity> WRITERS =
            Map.of("ada", person("ada"), "ben", person("ben"), "cem", person("cem"));
    private static final JsonMapper JSON = new JsonMapper();

    private static final String CLARITY = """
        {"key":"clarity","subject":"comment","form":"RUBRIC",
         "responsible":{"scope":"SUBJECT","role":"author"},"options":[{"key":"unclear"},{"key":"clear"}]}
        """;

    private final RunQuestions questions = mock();
    private final CriterionChecks checks = mock();
    private final RunOutcomes outcomes = mock();
    private final ItemIndexService items = mock();
    private final AccountIdentityQuery accounts = mock();
    private final ProviderPeople people = mock();
    private final Removals removals = mock();
    private final CriterionProblems problems = mock();
    private final UUID reviewId = UUID.randomUUID();
    private final Review review = mock();
    private final ReviewRun run = mock();
    private final ItemRef item = mock();
    private final RunResults results = new RunResults(
            questions, checks, outcomes, items, accounts, people, removals, problems, Clock.fixed(NOW, ZoneOffset.UTC));
    private final RunAuthority.Locked locked =
            new RunAuthority.Locked(review, run, List.of(), Map.of(), Set.of(), person -> person == CEM);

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
        when(run.getLastStartAttemptAt()).thenReturn(NOW);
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
                List.of(new Criteria.Criterion(1, 2, JSON.readTree(words), JSON.createArrayNode(), Set.of(9L))));
    }

    private static VerifiedResult proof() {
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
            addresses.put(name, new Address(ITEM, "v1", "discussion", name));
            makers.put(new PinnedEvidence.Place("discussion", name, "v1"), new Maker(writer, NOW));
            digests.put(new Spot(ITEM, "discussion", name), CanonicalDigest.sha256Hex(text));
        });
        return new VerifiedResult(
                cited, addresses, makers, Map.of("discussion", makers.keySet()), Set.of("discussion"), digests);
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
        verify(checks).admit(any(), answers.capture(), eq(NOW));
        return answers.getValue();
    }

    @Test
    void shouldStoreNothingAboutAPersonWhoWasRemovedOrChoseNoReviews() {
        var answers = admitted(said());
        verify(problems).announce(7, reviewId, NOW);
        verify(people, never()).idOf(person("ben"));
        verify(people, never()).idOf(person("cem"));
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

    @Test
    void shouldKeepThePlaceAndNotTheWordsOfARemovedPersonWhoIsQuoted() {
        assertThat(admitted(said()).claims()).singleElement().satisfies(claim -> {
            assertThat(claim.evidence())
                    .extracting(one -> one.partKey() + " " + one.quote() + " " + one.people())
                    .containsExactly("ada Fix this, says ada. [11]", "ben null []");
            assertThat(claim.evidence())
                    .allSatisfy(one -> assertThat(one.sourceDigest()).isNotNull());
        });
    }

    @Test
    void shouldNameTheCommentThatAFindingIsAboutAlsoWhenNothingInItIsQuoted() {
        var body = said();
        assertThat(admitted(body).claims().getFirst().evidence())
                .extracting(one -> one.partType() + " " + one.partKey() + " " + one.subject())
                .containsExactly("comment ada true", "comment ben false");
        ((ObjectNode) body.at("/findings/0")).putArray("quotes");
        ((ObjectNode) body.at("/findings/0")).putArray("searched").add(JSON.readTree("""
                {"scanned":4,"query":{"op":"search","item":"44","part":"change","text":"retry"}}
                """));
        clearInvocations(checks);
        var evidence = admitted(body).claims().getFirst().evidence();
        assertThat(evidence)
                .extracting(one -> one.kind() + " " + one.partType() + " " + one.partKey() + " " + one.subject())
                .containsExactly("LOCATION comment ada true", "SEARCH changed_file null false");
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
                .extracting(one -> given(one.requirement()).quote())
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
    void shouldLeaveAPracticeOpenOnlyWhenTheWorkflowRequiresTheWholeList() {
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

    private @Nullable String gapOf(JsonNode body) {
        clearInvocations(outcomes);
        results.admit(locked, body, proof());
        ArgumentCaptor<Function<ReviewTarget, @Nullable String>> gap = ArgumentCaptor.captor();
        verify(outcomes).answered(eq(locked), any(), gap.capture());
        ReviewTarget target = mock();
        when(target.getPracticeId()).thenReturn(9L);
        return gap.getValue().apply(target);
    }

    @Test
    void shouldAnswerAboutAPartThatWasReadAlsoWhenAnotherOneOfTheListWasNot() {
        var all = proof();
        var digests = new HashMap<>(all.digests());
        digests.keySet().removeIf(one -> "cem".equals(one.member()));
        var partly = new VerifiedResult(all.cited(), all.addresses(), all.makers(), all.listed(), Set.of(), digests);
        // No name stops the answer about Cem before its reads are looked at.
        when(accounts.resolveHolderAccountId(1L, "cem", "")).thenReturn(Optional.empty());
        assertThatIllegalArgumentException().isThrownBy(() -> results.admit(locked, said(), partly));

        var body = said();
        ((ObjectNode) body.at("/scopes/0")).put("complete", false);
        for (var list : List.of("checks", "findings")) ((ArrayNode) body.path(list)).remove(2);
        results.admit(locked, body, partly);
        var answers = ArgumentCaptor.forClass(RunAnswers.class);
        verify(checks).admit(any(), answers.capture(), eq(NOW));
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
