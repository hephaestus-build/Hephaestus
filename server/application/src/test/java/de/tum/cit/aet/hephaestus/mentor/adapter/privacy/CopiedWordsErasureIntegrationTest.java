package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopiedIdentities;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewPeoplePersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Which results of another developer a person's erasure deletes (#6506). Each record's own rows decide, at any age. A
 * result whose own copy record is complete goes only when that record names the person. The receipt of its job can name
 * them too, because the job read more after the result was admitted; then only the feedback whose record names them
 * goes. A record that is not complete names everyone whose words its result or feedback may hold.
 */
class CopiedWordsErasureIntegrationTest extends BaseIntegrationTest {
    private static final String SUBJECT = "4242";
    private static final long PRACTICE_VERSION_ID = 271_828;
    private static final long PROVIDER_ID = 31_415;
    private static final long WRITER_ACCOUNT = 161_803;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private FeedbackRepository pieces;

    @Autowired
    private FeedbackCopiedIdentities copies;

    @Autowired
    private HistoryCustodyQuery receipts;

    @Autowired
    private ResultSourceAuthorization authorization;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewPeoplePersonDataCatalog quotes;

    @Autowired
    private EvidenceRepository storedQuotes;

    @Autowired
    private SightingRepository sightings;

    @Autowired
    private ProblemRepository storedProblems;

    @Autowired
    private OwnerScope owners;

    private static final String COMPLETE = "{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[]}";
    private static final String INCOMPLETE =
            "{\"complete\":false,\"refused\":false,\"repositoryIds\":[],\"sourceJobIds\":[]}";

    private Scenario scenario;
    private IdentityProvider provider;
    private Result result;
    private UUID job;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://copied-words.example"));
        scenario = data.scenario(DefinitionTestFixtures.definition());
        result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)));
        job = data.job(result);
    }

    @Test
    void shouldKeepAResultWhoseOwnRecordDoesNotNameThePersonWhenItsJobReadThemLater() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        receipt("COMPLETE", SUBJECT);

        erase(person(job));

        assertThat(resultIsKept()).isTrue();
        assertThat(count(
                        "SELECT count(*) FROM review_item WHERE (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                        result.getId()))
                .as("the review item that holds the result's copy record")
                .isOne();
    }

    @Test
    void shouldKeepAResultWhoseCompleteRecordOnlyListsAJobThatCopiedThePerson() {
        UUID source = UUID.randomUUID();
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\",\"" + source + "\"]}");

        erase(person(source));

        assertThat(resultIsKept()).isTrue();
    }

    @Test
    void shouldDeleteAResultWhoseOwnRecordNamesThePersonWhenNoReceiptDoes() {
        recorded(COMPLETE);
        copied(SUBJECT);
        UUID feedback = feedback();

        erase(person());

        assertThat(resultIsKept()).isFalse();
        assertThat(count("SELECT count(*) FROM review_item WHERE review_id=?", result.getReviewId()))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
    }

    /** No record names the person, so the request names the result itself. */
    @Test
    void shouldDeleteAResultThatTheRequestNamesWithItsFeedbackAndKeepTheOthers() {
        recorded(COMPLETE);
        copied("another-person");
        UUID feedback = feedback();
        var other = anotherDevelopersResult();
        var named = person();
        var person = new PersonScope(
                named.accountId(),
                named.identities(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(result.getId()));
        var frozen = select(person);

        eraseInOrder(frozen, person);
        eraseInOrder(frozen, person);

        assertThat(resultIsKept()).isFalse();
        assertThat(count(
                        "SELECT count(*) FROM review_item WHERE (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                        result.getId()))
                .isZero();
        assertThat(feedbackIsKept(feedback)).isFalse();
        assertThat(count("SELECT count(*) FROM result WHERE id=?", other.getId()))
                .isOne();
    }

    @Test
    void shouldKeepAnotherResultOfTheJobWhoseResultCopiedThePerson() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        copied("another-person");
        var copying = data.result(data.onOtherWork(scenario), ResultOutcome.MET, Instant.now());
        record(copying, job, "{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        copied(copying, SUBJECT);

        erase(person());

        assertThat(count("SELECT count(*) FROM result WHERE id=?", copying.getId()))
                .isZero();
        assertThat(resultIsKept()).isTrue();
    }

    /** The job is gone, and the result's own rows still name the person. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"custody\":{\"complete\":false,\"refused\":false,\"repositoryIds\":[],\"sourceJobIds\":[]}}",
                "{\"custody\":{\"complete\":false,\"refused\":true,\"repositoryIds\":[],\"sourceJobIds\":[]}}"
            })
    void shouldDeleteAResultWithoutACompleteRecordWhoseOwnRowsNameThePerson(String detail) {
        detail(result, job, detail);
        copied(SUBJECT);
        jdbc.update("DELETE FROM review_job WHERE id=?", job);

        erase(person());

        assertThat(resultIsKept()).isFalse();
    }

    @Test
    void shouldKeepAResultWithoutACompleteRecordWhenOnlyAJobBehindItNamesThePerson() {
        UUID source = UUID.randomUUID();
        recorded("{\"complete\":false,\"repositoryIds\":[],\"sourceJobIds\":[\"" + source + "\"]}");
        copied("another-person");

        erase(person(job, source));

        assertThat(resultIsKept()).isTrue();
    }

    /** A job vouches for its results only when its receipt names everyone whose words it copied. */
    @ParameterizedTest
    @ValueSource(strings = {"COMPLETE", "UNKNOWN"})
    void shouldLetOnlyAJobWithACompleteReceiptVouchForItsResults(String dependencies) {
        receipt(dependencies, SUBJECT);

        assertThat(receipts.find(result.getWorkspaceId(), List.of(job)).complete())
                .isEqualTo(dependencies.equals("COMPLETE"));
    }

    @Test
    void shouldDeleteAResultFromBeforeTheCurrentResultModelWhenItsReviewCopiedThePerson() {
        recorded(COMPLETE);
        asOwnerOfHistory(() -> jdbc.update("UPDATE result SET evidence_version=0 WHERE id=?", result.getId()));

        erase(person(result.getReviewId()));

        assertThat(resultIsKept()).isFalse();
    }

    @Test
    void shouldKeepFeedbackWhoseOwnRecordDoesNotNameThePersonWhenItsJobReadThem() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID feedback = feedback();
        composedFrom(feedback, "another-person");

        erase(person(job));

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(feedback)).isTrue();
    }

    @Test
    void shouldDeleteFeedbackWhoseOwnRecordNamesThePersonWhenItsResultStays() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID naming = feedback();
        composedFrom(naming, "another-person", SUBJECT);
        UUID other = feedback();
        composedFrom(other);

        erase(person());

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(naming)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE feedback_id=?", naming))
                .isZero();
    }

    /**
     * The sends of another developer's feedback stay when a person's erasure deletes that feedback. An uncertain send
     * would then hold its work for good (#6460).
     */
    @Test
    void shouldReleaseTheWorkOfAnotherDevelopersFeedbackThatItDeletes() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID naming = feedback();
        composedFrom(naming, SUBJECT);
        UUID kept = feedback();
        composedFrom(kept);
        UUID released = uncertainSend(naming);
        UUID held = uncertainSend(kept);
        var person = person();
        var frozen = select(person);
        UUID late = feedback();
        composedFrom(late, SUBJECT);
        UUID lateSend = uncertainSend(late);

        eraseInOrder(frozen, person);

        assertThat(feedbackIsKept(naming)).isFalse();
        assertThat(resolution(released)).isEqualTo("ERASED");
        assertThat(feedbackIsKept(late)).isFalse();
        assertThat(resolution(lateSend))
                .as("the result step deletes the feedback that the selection does not name")
                .isEqualTo("ERASED");
        assertThat(feedbackIsKept(kept)).isTrue();
        assertThat(resolution(held))
                .as("its feedback stays, so a check can prove it")
                .isNull();
    }

    /** The ended send of a feedback whose write nothing proved yet; it holds the work for later sends. */
    private UUID uncertainSend(UUID feedback) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state,
                  stop_reason, subject_account_id, attempts, max_attempts, write_started_at, next_attempt_at, ended_at,
                  created_at, updated_at, wanted, seen)
                VALUES (?, ?, 'WORK_COMMENT', 'POST', 'work-target:' || ? || ':gitlab:1#1', 'feedback:' || ? || ':1:POST',
                  'v0:' || gen_random_uuid(), 'UNCERTAIN', 'WRITE_UNCONFIRMED', ?, 8, 8, now(), now(), now(), now(), now(), 'PRESENT', 'UNKNOWN')
                """,
                id,
                result.getWorkspaceId(),
                result.getWorkspaceId(),
                feedback.toString(),
                result.getAboutAccountId());
        return id;
    }

    private @Nullable String resolution(UUID action) {
        return jdbc.queryForObject(
                "SELECT uncertainty_resolution FROM agent_action WHERE id = ?", String.class, action);
    }

    @Test
    void shouldDeleteFeedbackWithACompleteRecordWhenItsResultCopiedThePerson() {
        recorded(COMPLETE);
        copied(SUBJECT);
        UUID feedback = feedback();
        composedFrom(feedback);

        erase(person());

        assertThat(feedbackIsKept(feedback)).isFalse();
    }

    /** A merger or an assignee wrote nothing there, so the developer keeps the result and its feedback (#7709). */
    @ParameterizedTest
    @MethodSource("namesOutsideTheWords")
    void shouldKeepAResultAndFeedbackThatOnlyNameThePerson(BiFunction<Result, UUID, String> login) {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        named(result);
        // The sequence starts low, and a digit of a low id is also in the words of the fixture.
        asOwnerOfHistory(() ->
                jdbc.update("UPDATE result SET practice_version_id=? WHERE id=?", PRACTICE_VERSION_ID, result.getId()));
        UUID feedback = feedback();
        record(feedback, null, List.of(result.getId()));
        fileNote(feedback, "Ask the maintainer before you merge.");
        shownIn(answer(UUID.randomUUID()), feedback);
        assertThat(copies.recorded(result.getWorkspaceId(), List.of(feedback)).get(feedback))
                .containsExactly(identity().named());
        var person = mirrored(login.apply(result, feedback), "Erika Muster");

        var exported = export(person);
        assertThat(exported.get("feedback"))
                .noneMatch(row -> row.path("id").asString().equals(feedback.toString()));
        assertThat(exported.get("result"))
                .noneMatch(
                        row -> row.path("id").asString().equals(result.getId().toString()));
        erase(person);

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(feedback)).isTrue();
        assertThat(count("SELECT count(*) FROM review_item_copied_identity WHERE subject=?", SUBJECT))
                .as("the record names the erased person no more")
                .isZero();
        var custody = authorization.custody(result.facts());
        assertThat(custody.complete())
                .as("a reader still accepts the copy record")
                .isTrue();
        assertThat(custody.refused()).isFalse();
        assertThat(custody.copiedIdentities()).isEmpty();
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE subject=?", SUBJECT))
                .isZero();
    }

    static Stream<Named<BiFunction<Result, UUID, String>>> namesOutsideTheWords() {
        return Stream.of(
                outside("no place", "merger-login"),
                outside("the tool of the item", "tool"),
                outside("the kind of the item", "pull_request"),
                outside("a column of the result", "example_note"),
                outside("a column of the sighting", "next_step"),
                outside("a column of the feedback", "composition"),
                outside("a column of the copy", "chat_state"),
                outside("a column of the quote", "source_path"),
                outside("a key in the basis", "head"),
                outside("a key in the answer", "arguments"),
                outside("the outcome", "not_met"),
                outside("a source kind", "pull-request"),
                outside("the type of the basis", "introduced"),
                outside("the destination of the feedback", "practice_page"),
                outside("the audience of the feedback", "open"),
                outside("the role of the answer", "assistant"),
                outside("the tool that the answer called", "show_feedback"),
                outside("the type of a block of the answer", "thinking"),
                outside("the thinking level", "medium"),
                outside("the thinking level of the provider", "high"),
                outside("a part of an id that the answer names", "D9CD"),
                outside("a numeric id", Long.toString(PRACTICE_VERSION_ID)),
                Named.of(
                        "a year",
                        (of, feedback) -> Integer.toString(
                                of.getRecordedAt().atZone(ZoneOffset.UTC).getYear())),
                Named.of(
                        "a part of the id of the result",
                        (of, feedback) -> of.getId().toString().substring(9, 13)),
                Named.of(
                        "a part of the id of the feedback",
                        (of, feedback) -> feedback.toString().substring(9, 13)));
    }

    private static Named<BiFunction<Result, UUID, String>> outside(String place, String login) {
        return Named.of(place, (of, feedback) -> login);
    }

    /** A place for words. {@code path} leads to it in a JSON column, and {@code value} is then JSON. */
    private record Words(
            String table, String column, @Nullable String path, String value) {}

    /** At least one case for each searched column. {@link #shouldSearchEachTextColumnOrNameItAsUnsearched} reads the columns. */
    static Stream<Words> searchedWords() {
        return Stream.of(
                new Words("result", "summary", null, "Ask merger-login."),
                new Words("result", "explanation", null, "The change is merger-logins work."),
                new Words("result", "warrants", "{openQuestions}", "[{\"openQuestion\":\"Did merger-login see it?\"}]"),
                new Words("result", "example_note", null, "_merger-login_"),
                new Words("result", "facts", "{read}", "[{\"source\":\"thread\",\"missed\":[\"merger-login\"]}]"),
                new Words("problem", "key", null, "key:ask-merger-login"),
                new Words("sighting", "statement", null, "Ask merger-login."),
                new Words("sighting", "explanation", null, "Ask\nErika\r\nMuster."),
                new Words("sighting", "basis", "{explanation}", "\"The change is Erika Musters work.\""),
                new Words("sighting", "next_step", null, "Ask _merger-login_."),
                new Words("evidence", "quote", null, "Reviewed-by:\nMERGER-LOGIN"),
                new Words("evidence", "source_path", null, "inputs/merger-login/diff.patch"),
                new Words("evidence", "path", null, "docs/merger-login.md"),
                new Words("evidence", "part_native_id", null, "merger-login"),
                new Words("evidence", "part_scope", null, "board of merger-login"),
                new Words("evidence", "part_label", null, "Ask Erika Muster"),
                new Words("evidence", "call", null, "read-merger-login"),
                new Words("feedback", "body", null, "Ask Erika Muster before you merge."),
                new Words(
                        "feedback",
                        "composition",
                        "{readback}",
                        "[{\"status\":\"FOUND\",\"body\":\"Ask\\nErika Muster.\"}]"),
                new Words("feedback_copy", "body", null, "Ask Erika Muster before you merge."),
                new Words("conversation_entry", "text", null, "Ask Erika Muster before you merge."),
                new Words(
                        "conversation_entry",
                        "payload",
                        "{message,content,1,arguments,text}",
                        "\"The change is\\nmerger-logins work.\""),
                new Words(
                        "conversation_entry",
                        "payload",
                        "{message,content,1,arguments,feedbackId}",
                        "\"the one for merger-login\""),
                new Words("conversation_entry", "payload", "{message,content,1,id}", "\"merger-login:0\""),
                new Words("conversation_entry", "payload", "{message,responseId}", "\"merger-login-1\""),
                new Words(
                        "conversation_entry",
                        "payload",
                        "{message,content,0,thinkingSignature}",
                        "\"[{\\\"type\\\":\\\"reasoning.summary\\\",\\\"summary\\\":\\\"Ask merger-login.\\\"}]\""));
    }

    @ParameterizedTest
    @MethodSource("searchedWords")
    void shouldSelectAResultOrFeedbackThatOnlyNamesThePersonWhenAnyStoredTextRepeatsTheirName(Words words) {
        recorded(COMPLETE);
        named(result);
        UUID feedback = feedback();
        record(feedback, List.of(identity().named()), List.of(result.getId()));
        fileNote(feedback, "Ask the maintainer before you merge.");
        UUID answer = answer(UUID.randomUUID());
        shownIn(answer, feedback);
        boolean ofResult = Set.of("result", "problem", "sighting", "evidence").contains(words.table());
        asOwnerOfHistory(() -> assertThat(jdbc.update(
                        "UPDATE " + words.table() + " SET " + words.column() + "="
                                + (words.path() == null
                                        ? "?"
                                        : "jsonb_set(COALESCE(" + words.column() + ",'{}'),'" + words.path()
                                                + "',CAST(? AS jsonb))")
                                + " WHERE "
                                + switch (words.table()) {
                                    case "problem" -> "id=(SELECT problem_id FROM sighting WHERE result_id=?)";
                                    case "sighting" -> "result_id=?";
                                    case "evidence" -> "ordinal=0 AND result_id=?";
                                    case "feedback_copy" -> "kind='FILE_NOTE' AND feedback_id=?";
                                    default -> "id=?";
                                },
                        words.value(),
                        switch (words.table()) {
                            case "result", "problem", "sighting", "evidence" -> result.getId();
                            case "conversation_entry" -> answer;
                            default -> feedback;
                        }))
                .isOne());
        // The profile and the text can space a name in different ways.
        var person = mirrored("merger-login", "Erika  Muster");

        var exported = export(person);
        assertThat(exported.get("result")).hasSize(ofResult ? 1 : 0);
        // The feedback rests on the result and goes with it.
        assertThat(exported.get("feedback"))
                .extracting(row -> row.path("id").asString())
                .containsExactly(feedback.toString());
        erase(person);

        assertThat(resultIsKept()).isEqualTo(!ofResult);
        assertThat(feedbackIsKept(feedback)).isFalse();
    }

    /** Add a new column to {@link #searchedWords}, or to {@link SearchedText} if it holds no words. */
    @ParameterizedTest
    @EnumSource(SearchedText.class)
    void shouldSearchEachTextColumnOrNameItAsUnsearched(SearchedText searched) {
        String table = searched.name().toLowerCase(Locale.ROOT);
        var columns = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema='public' AND table_name=?"
                        + " AND data_type NOT IN ('uuid','bigint','integer','smallint','boolean')",
                String.class,
                table);

        assertThat(columns)
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                searchedWords()
                                        .filter(words -> words.table().equals(table))
                                        .map(Words::column)
                                        .distinct(),
                                searched.unsearched().stream()
                                        .filter(place -> !place.contains(".") && !place.contains("[")))
                        .toList());
    }

    @Test
    void shouldKeepTheItemKindSeparateFromTheWordsOfTheResult() {
        recorded(COMPLETE);
        named(result);
        var other = anotherDevelopersResult();
        named(other);
        asOwnerOfHistory(() ->
                jdbc.update("UPDATE result SET summary='Ask pull_request before merging.' WHERE id=?", other.getId()));
        var own = export(account());
        for (String store : List.of("result", "review_item")) {
            assertThat(own.get(store))
                    .filteredOn(row -> row.has("item_kind"))
                    .singleElement()
                    .satisfies(
                            row -> assertThat(row.path("item_kind").asString()).isEqualTo("scm.pull_request"));
        }
        var person = mirrored("pull_request", "Erika Muster");
        assertThat(export(person).get("result")).singleElement().satisfies(row -> {
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id");
            assertThat(row.path("id").asString()).isEqualTo(other.getId().toString());
        });
        erase(person);
        assertThat(resultIsKept()).isTrue();
        assertThat(count("SELECT count(*) FROM result WHERE id=?", other.getId()))
                .isZero();
    }

    @Test
    void shouldNameNoWriterOfAQuoteInTheExportOfAResult() {
        wrote(result, "result_id=?", List.of("another-person"), 987_654_321L);

        assertThat(export(account()).get("result"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("evidence"))
                        .hasSizeGreaterThan(1)
                        .allSatisfy(quote -> {
                            assertThat(quote.path("quote").isString()).isTrue();
                            assertThat(quote.propertyNames()).doesNotContain("writer_keys", "writer_account_ids");
                        }));
    }

    @Test
    void shouldExportWhenAndWhyAnEarlierReleaseEndedTheResult() {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE result SET ended_at=recorded_at, end_reason='WORK_CHANGED' WHERE id=?", result.getId()));

        assertThat(export(account()).get("result")).singleElement().satisfies(row -> {
            assertThat(row.path("end_reason").asString()).isEqualTo("WORK_CHANGED");
            assertThat(row.path("ended_at")).isEqualTo(row.path("recorded_at"));
        });
    }

    /** The erasure deletes the newer result, because it copied the person. The older one is about somebody else. */
    @Test
    void shouldKeepAResultReplacedWhenTheErasureDeletesTheNewerOne() {
        recorded(COMPLETE);
        var newer = data.result(scenario, ResultOutcome.MET, Instant.now());
        record(newer, data.job(newer), COMPLETE);
        copied(newer, SUBJECT);
        String replaced = "SELECT count(*) FROM result r WHERE r.id=? AND " + ResultRepository.REPLACED;
        assertThat(count(replaced, result.getId())).isOne();

        erase(person());

        assertThat(count("SELECT count(*) FROM result WHERE id=?", newer.getId()))
                .isZero();
        assertThat(count(replaced, result.getId())).isOne();
    }

    static Stream<Named<PersonScope>> writersOfAQuote() {
        // The key finds a person without an account. The account finds a person who unlinked the tool.
        return Stream.of(
                Named.of("by their key", writer(null, SUBJECT)),
                Named.of("by their account", writer(WRITER_ACCOUNT, "another-subject")));
    }

    /** The quote also has the words of a second person. A person's erasure binds no workspace and reaches each of them. */
    @ParameterizedTest
    @MethodSource("writersOfAQuote")
    void shouldEndAQuoteThatThePersonWroteWithSomebodyElseInAResultAboutAnotherDeveloper(PersonScope person) {
        var elsewhere = data.result(
                data.inAnotherWorkspace(scenario),
                ResultOutcome.NOT_MET,
                Instant.now().minus(Duration.ofHours(1)));
        for (var each : List.of(result, elsewhere)) {
            wrote(each, "problem_id IS NOT NULL AND result_id=?", List.of("another-person", SUBJECT), WRITER_ACCOUNT);
            wrote(each, "problem_id IS NULL AND result_id=?", List.of("another-person"), 987_654_321L);
        }
        var store = quotes.contributors().stream()
                .filter(each -> each.store().equals("evidence_author"))
                .findFirst()
                .orElseThrow();

        var selected = store.select(person);
        assertThat(PersonDataBundles.records(store, selected, person))
                .hasSize(2)
                .allSatisfy(row -> {
                    assertThat(row.path("quote").isString()).isTrue();
                    assertThat(row.propertyNames()).doesNotContain("writer_keys", "writer_account_ids");
                });
        Long erased = transactions.execute(status -> store.erase(selected, person));
        assertThat(erased).isEqualTo(2);

        assertThat(count(
                        "SELECT count(*) FROM evidence WHERE problem_id IS NOT NULL AND result_id=? AND digest IS NOT NULL"
                                + " AND num_nonnulls(quote,writer_keys,writer_account_ids)=0",
                        result.getId()))
                .as("the row and its digest stay without the words and the writers")
                .isOne();
        assertThat(count(
                        "SELECT count(*) FROM evidence WHERE problem_id IS NULL AND result_id=? AND quote IS NOT NULL",
                        result.getId()))
                .as("the quote of somebody else stays")
                .isOne();
        assertThat(store.select(person).rows()).isEmpty();
    }

    /** The row security of these tables limits a bound workspace. Without one, each read names the workspace itself. */
    @Test
    void shouldReadTheQuotesAndProblemsOfAResultOnlyInItsWorkspace() {
        var elsewhere = data.result(data.inAnotherWorkspace(scenario), ResultOutcome.NOT_MET, Instant.now());
        var ids = List.of(result.getId(), elsewhere.getId());
        var problems = jdbc.query(
                "SELECT problem_id FROM sighting WHERE result_id IN (?,?)",
                (row, number) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                ids.toArray());
        long workspace = Objects.requireNonNull(scenario.workspace().getId());

        assertThat(sightings.findByWorkspaceIdAndResultIdIn(workspace, ids))
                .isNotEmpty()
                .allSatisfy(sighting -> assertThat(sighting.getResultId()).isEqualTo(result.getId()));
        assertThat(storedQuotes.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(workspace, ids))
                .isNotEmpty()
                .allSatisfy(quote -> assertThat(quote.getResultId()).isEqualTo(result.getId()));
        assertThat(storedProblems.findByWorkspaceIdAndIdIn(workspace, problems))
                .isNotEmpty()
                .allSatisfy(problem -> assertThat(problem.getWorkspaceId()).isEqualTo(workspace));
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            for (String table : List.of("problem", "sighting", "evidence"))
                assertThat(jdbc.queryForList("SELECT DISTINCT workspace_id FROM " + table, Long.class))
                        .as(table)
                        .containsExactly(workspace);
            assertThat(jdbc.update("UPDATE evidence SET quote=NULL WHERE result_id=?", elsewhere.getId()))
                    .as("a write in another workspace")
                    .isZero();
        });
    }

    private void wrote(Result of, String quotesOfResult, List<String> subjects, long account) {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE evidence SET writer_keys=string_to_array(?,','), writer_account_ids=ARRAY[?::bigint] WHERE "
                        + quotesOfResult,
                subjects.stream()
                        .map(subject -> SourceDependencies.writer(new PersonIdentity(PROVIDER_ID, subject, null)))
                        .collect(Collectors.joining(",")),
                account,
                of.getId()));
    }

    private static PersonScope writer(@Nullable Long account, String subject) {
        return new PersonScope(
                account,
                List.of(new PersonIdentity(PROVIDER_ID, subject, null)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    @Test
    void shouldDeleteAResultThatNamesThePersonAndAlsoCopiedTheirWords() {
        recorded(COMPLETE);
        named(result);
        copied(SUBJECT);

        erase(mirrored("merger-login", "Erika Muster"));

        assertThat(resultIsKept()).isFalse();
    }

    /** More than a mark of the name would remain. JSON writes a line break and a quote as an escape. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Ask merger-login.",
                "Reviewed by\nMERGER-LOGIN",
                "Erika \"Eri\" Muster (she) merged it.",
                "The change is merger-logins work.",
                "_merger-login_",
                "请merger-login检查",
            })
    void shouldDeleteAResultThatOnlyNamesThePersonWhenItsTextRepeatsTheirName(String text) {
        recorded(COMPLETE);
        named(result);
        var other = anotherDevelopersResult();
        named(other);
        asOwnerOfHistory(() -> {
            jdbc.update("UPDATE result SET summary=? WHERE id=?", text, result.getId());
            jdbc.update("UPDATE sighting SET explanation=? WHERE result_id=?", text, other.getId());
        });

        erase(mirrored("merger-login", "Erika \"Eri\" Muster (she)"));

        assertThat(resultIsKept()).isFalse();
        assertThat(count("SELECT count(*) FROM result WHERE id=?", other.getId()))
                .as("the result whose words about a problem repeat the name")
                .isZero();
        assertThat(count("SELECT count(*) FROM review_item WHERE review_id=?", result.getReviewId())
                        + count("SELECT count(*) FROM review_item WHERE review_id=?", other.getReviewId()))
                .as("the review items go with their results")
                .isZero();
    }

    /** A run records who wrote a quote, and nobody whom the quote names. */
    @ParameterizedTest
    @CsvSource({
        "true, Ask merger-login., false",
        "true, Ask somebody else., true",
        "false, Ask Erika Muster., false",
        "false, Ask @merger-login., false",
        "false, Ask merger-login., true"
    })
    void shouldDeleteAResultWithoutARecordOnlyWhenAQuoteNamesThePerson(boolean tookPart, String quote, boolean kept) {
        var recorded = anotherDevelopersResult();
        var elsewhere =
                data.result(data.scenario(DefinitionTestFixtures.definition()), ResultOutcome.NOT_MET, Instant.now());
        for (var each : List.of(result, recorded, elsewhere))
            asOwnerOfHistory(() -> assertThat(jdbc.update(
                            "UPDATE evidence SET quote=? WHERE ordinal=0 AND result_id=?", quote, each.getId()))
                    .isOne());
        var person = sourcesOf(mirrored("merger-login", "Erika Muster"), tookPart);

        assertThat(export(person).get("result"))
                .hasSize(kept ? 0 : 1)
                .allSatisfy(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        erase(person);

        assertThat(resultIsKept()).isEqualTo(kept);
        assertThat(count("SELECT count(*) FROM result WHERE id=?", recorded.getId()))
                .as("the result whose complete record does not name the person")
                .isOne();
        assertThat(count("SELECT count(*) FROM result WHERE id=?", elsewhere.getId()))
                .as("the result of a workspace where the person was not active")
                .isOne();
    }

    @Test
    void shouldDeleteFeedbackWithoutACompleteRecordOnlyWhenItNamesThePerson() {
        UUID naming = feedback(result, result.getAboutAccountId(), "Ask Erika Muster before you merge.");
        UUID other = feedback();

        erase(sourcesOf(mirrored("merger-login", "Erika Muster"), false));

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(naming)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
    }

    /** The report of a trial quotes the work and names no writer. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldClearTheReportOfATrialWithoutARecordOnlyWhenThePersonTookPartInItsWork(boolean tookPart) {
        UUID trial = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(r)
                  || jsonb_build_object('id', ?::text, 'kind', 'TRIAL', 'origin', 'TRIAL', 'event_id', NULL, 'batch_id', NULL,
                                        'request_key', NULL, 'request_digest', NULL, 'status', 'COMPLETE',
                                        'stop_reason', NULL, 'report', '{"schemaVersion":1,"candidates":[]}'::jsonb))).*
                  FROM review r WHERE r.id = ?
                """, trial.toString(), result.getReviewId());
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).* FROM review_practice p WHERE p.review_id = ?
                """, trial.toString(), result.getReviewId());
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'state', 'TRIED', 'job_id', NULL, 'detail', NULL))).*
                  FROM review_item m WHERE m.review_id = ?
                """, trial.toString(), result.getReviewId());

        erase(sourcesOf(person(), tookPart));

        assertThat(count("SELECT count(*) FROM review WHERE report IS NULL AND id=?", trial))
                .isEqualTo(tookPart ? 1 : 0);
    }

    /** The person took part in the work of {@link #result}, or in other work of its workspace. */
    private PersonScope sourcesOf(PersonScope person, boolean tookPart) {
        var work = tookPart ? scenario : data.onOtherWork(scenario);
        return person.withSources(
                List.of(), List.of(), List.of(Objects.requireNonNull(work.item().getSourceId())));
    }

    @Test
    void shouldKeepAResultWhoseTextHoldsTheNameOnlyInsideAnotherWord() {
        recorded(COMPLETE);
        named(result);
        asOwnerOfHistory(
                () -> jdbc.update("UPDATE result SET summary='The annotation is missing.' WHERE id=?", result.getId()));

        erase(mirrored("anno", "Tati"));

        assertThat(resultIsKept()).isTrue();
    }

    @Test
    void shouldDeleteOnlyTheFeedbackThatRepeatsTheNameOfAPersonWhomItOnlyNames() {
        recorded(COMPLETE);
        named(result);
        UUID repeating = feedback(result, result.getAboutAccountId(), "Ask Erika Muster before you merge.");
        record(repeating, List.of(identity().named()), List.of(result.getId()));
        UUID other = feedback();
        record(other, List.of(identity().named()), List.of(result.getId()));

        var person = mirrored("tool", "Erika Muster");
        assertThat(export(person).get("feedback"))
                .extracting(row -> row.path("id").asString())
                .containsExactly(repeating.toString());
        erase(person);

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(repeating)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
    }

    /** A note keeps its words in the copy alone, and a card in a conversation keeps them in the answer. */
    @Test
    void shouldDeleteFeedbackWhoseNoteOrConversationAnswerRepeatsTheName() {
        recorded(COMPLETE);
        UUID note = feedback();
        UUID card = feedback();
        UUID unconfirmed = feedback();
        UUID other = feedback();
        for (UUID each : List.of(note, card, unconfirmed, other))
            record(each, List.of(identity().named()), List.of(result.getId()));
        fileNote(note, "Ask Erika Muster before you merge.");
        fileNote(other, "Ask the maintainer before you merge.");
        UUID turn = UUID.randomUUID();
        UUID answer = answer(turn);
        shownIn(answer, card);
        asOwnerOfHistory(() -> {
            jdbc.update(
                    "UPDATE conversation_entry SET payload=jsonb_set(payload,'{message,content,1,arguments,text}',"
                            + "to_jsonb(CAST('Ask' || chr(10) || 'Erika Muster.' AS text))) WHERE id=?",
                    answer);
            jdbc.update(
                    "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,conversation_turn_id,"
                            + "created_at) VALUES(?,?,?,'CHAT_TURN',0,'FAILED',?,now())",
                    UUID.randomUUID(),
                    result.getWorkspaceId(),
                    unconfirmed,
                    turn);
        });

        erase(mirrored("merger-login", "Erika Muster"));

        assertThat(feedbackIsKept(note)).isFalse();
        assertThat(feedbackIsKept(card)).isFalse();
        assertThat(feedbackIsKept(unconfirmed)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(resultIsKept()).isTrue();
    }

    /** An answer of the turn that thinks and calls a link tool, as Pi stores it. The model can write an id in capitals. */
    private UUID answer(UUID turn) {
        UUID id = UUID.randomUUID();
        asOwnerOfHistory(() -> jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,turn_id,seq,kind,surface,"
                        + "text,payload,created_at) VALUES(?,?,?,?,?,1,'ANSWER','APP','Here it is.',CAST(? AS jsonb),now())",
                id,
                result.getWorkspaceId(),
                UUID.randomUUID(),
                result.getAboutAccountId(),
                turn,
                """
                {"type":"message","id":"a1b2c3d4","parentId":null,"timestamp":"2026-01-02T03:04:05.000Z","message":{
                 "role":"assistant","api":"openai-completions","provider":"gateway","model":"served-model",
                 "thinkingLevel":"medium","providerThinkingLevel":"high","stopReason":"toolUse","content":[
                  {"type":"thinking","thinking":"I look at it first.","thinkingSignature":"reasoning_content"},
                  {"type":"toolCall","id":"call_1","name":"show_feedback",
                  "arguments":{"feedbackId":"0F8FAD5B-D9CD-469F-A165-70867728950E","text":"Look at this."}}]}}
                """));
        return id;
    }

    private void shownIn(UUID answer, UUID feedback) {
        asOwnerOfHistory(() -> jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,conversation_entry_id,"
                        + "created_at) VALUES(?,?,?,'CHAT_TURN',1,'FAILED',?,now())",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                feedback,
                answer));
    }

    private void fileNote(UUID feedback, String body) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,created_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'FILE_NOTE',0,'src/Example.java',?,'FAILED',now())
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state)
                SELECT id,workspace_id,feedback_id,'PRESENT','NOTHING',
                       state FROM sample JOIN stored USING(id)
                """, UUID.randomUUID(), result.getWorkspaceId(), feedback, body);
    }

    /** The restriction of the person can remove their profile while the request waits, and the request keeps the names. */
    @Test
    void shouldDecideLateFeedbackByTheNamesOfTheRequestAndLeaveNoRowOfThePerson() {
        recorded(COMPLETE);
        var person = mirrored("merger-login", "Erika Muster");
        var frozen = select(person);
        jdbc.update(
                "UPDATE \"user\" SET login='erased:'||id,name=NULL WHERE id=?",
                person.userIds().getFirst());
        UUID repeating = feedback(result, result.getAboutAccountId(), "Ask merger-login before you merge.");
        record(repeating, List.of(identity().named()), List.of(result.getId()));
        UUID other = feedback();
        record(other, List.of(identity().named()), List.of(result.getId()));

        eraseInOrder(frozen, person);

        assertThat(feedbackIsKept(repeating)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE subject=?", SUBJECT))
                .isZero();
    }

    /** The result step ran before this feedback came, so the row with words must stay for another erasure to find. */
    @Test
    void shouldKeepTheRowOfFeedbackWithWordsThatCameAfterTheStepThatDeletesIt() {
        recorded(COMPLETE);
        var person = person();
        var frozen = Objects.requireNonNull(select(person).get("feedback_copied_identity"));
        UUID late = feedback();
        composedFrom(late, SUBJECT);
        UUID named = feedback();
        record(named, List.of(identity().named()), List.of(result.getId()));
        var rows = practices.contributors().stream()
                .filter(store -> store.store().equals("feedback_copied_identity"))
                .findFirst()
                .orElseThrow();

        long erased = Objects.requireNonNull(transactions.execute(status -> rows.erase(frozen, person)));

        assertThat(erased).isOne();

        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE feedback_id=?", late))
                .isOne();
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE feedback_id=?", named))
                .isZero();
    }

    /** Without a complete record nothing tells whether the piece holds the words of a person whom a result names. */
    @Test
    void shouldDeleteFeedbackOfAnIncompleteRecordAlsoWhenAnotherResultOnlyNamesThePerson() {
        recorded(INCOMPLETE);
        named(anotherDevelopersResult());
        UUID feedback = feedback();
        record(feedback, null, List.of(result.getId()));

        erase(mirrored("merger-login", "Erika Muster"));

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(feedback)).isFalse();
    }

    /** Feedback written after the erasure froze its selection: its own record still decides. */
    @Test
    void shouldDeleteOnlyTheLateFeedbackThatNamesThePerson() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        var person = person(job);
        var frozen = select(person);
        UUID naming = feedback();
        composedFrom(naming, SUBJECT);
        UUID other = feedback();
        composedFrom(other, "another-person");

        var erased = eraseInOrder(frozen, person);

        assertThat(feedbackIsKept(naming)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(erased.get("result")).isOne();
    }

    @Test
    void shouldKeepFeedbackWithoutACompleteRecordWhenOnlyItsJobNamesThePerson() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID feedback = feedback();
        record(feedback, null, List.of(result.getId()));

        erase(person(job));

        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(feedback)).isTrue();
    }

    @Test
    void shouldNameNobodyOfAnotherWorkspaceWhenAPieceNamesItsReviewOrResult() {
        recorded(COMPLETE);
        copied("own-person");
        var foreign = data.result(data.scenario(DefinitionTestFixtures.definition()), ResultOutcome.MET, Instant.now());
        detail(foreign, null, "{\"custody\":" + COMPLETE + "}");
        copied(foreign, SUBJECT);
        long workspace = result.getWorkspaceId();
        assertThat(foreign.getWorkspaceId()).isNotEqualTo(workspace);

        for (var copied : List.of(
                copies.of(workspace, result.getReviewId(), null, List.of(result.getId(), foreign.getId())),
                copies.of(workspace, foreign.getReviewId(), null, List.of(result.getId()))))
            assertThat(copied.people()).extracting(PersonCopyIdentity::subject).containsExactly("own-person");
    }

    /** Why the records of the results behind a piece do not tell everyone whose words they copied. */
    enum Untold {
        OWN_INCOMPLETE,
        OWN_ERASED,
        CITED_INCOMPLETE,
        CITED_ERASED,
        NO_OWN_RESULT
    }

    /** The piece can hold words of anybody, so it names everyone whom a stored result of the workspace copied. */
    @ParameterizedTest
    @EnumSource(Untold.class)
    void shouldNameTheWorkspacePeopleWhenARecordBehindAPieceDoesNotNameEveryone(Untold untold) {
        recorded(untold == Untold.OWN_INCOMPLETE ? INCOMPLETE : COMPLETE);
        var cited = anotherDevelopersResult();
        if (untold == Untold.CITED_INCOMPLETE) detail(cited, null, "{\"custody\":" + INCOMPLETE + "}");
        copied(anotherDevelopersResult(), SUBJECT);
        if (untold == Untold.OWN_ERASED) eraseReviewItem(result);
        if (untold == Untold.CITED_ERASED) eraseReviewItem(cited);
        UUID piece = feedback();

        transactions.executeWithoutResult(status -> copies.record(
                pieces.findByIdAndWorkspaceId(piece, result.getWorkspaceId()).orElseThrow(),
                copies.of(
                        result.getWorkspaceId(),
                        untold == Untold.NO_OWN_RESULT ? UUID.randomUUID() : result.getReviewId(),
                        null,
                        List.of(result.getId(), cited.getId()))));

        assertThat(copies.recorded(result.getWorkspaceId(), List.of(piece)).get(piece))
                .containsExactly(identity());
        assertThat(count("SELECT count(*) FROM feedback WHERE id=? AND copied_identities_recorded", piece))
                .as("the record does not claim to be complete")
                .isZero();

        erase(person());

        assertThat(feedbackIsKept(piece)).isFalse();
    }

    /** As an erasure does it: the review item goes in a step before its result. */
    private void eraseReviewItem(Result of) {
        asOwnerOfHistory(() -> {
            for (String table : List.of("review_item_copied_identity", "review_item"))
                jdbc.update(
                        "DELETE FROM " + table + " WHERE workspace_id=? AND review_id=?",
                        of.getWorkspaceId(),
                        of.getReviewId());
        });
    }

    /** A review of the runtime has no job, and retention deletes the job of an earlier review before its result. */
    @Test
    void shouldNameOnlyThePeopleOfItsReviewAndItsCitedResultsWhenTheirRecordsAreComplete() {
        detail(result, null, "{\"custody\":" + COMPLETE + "}");
        copied("own-person");
        var cited = anotherDevelopersResult();
        copied(cited, "cited-person");
        var other = anotherDevelopersResult();
        copied(other, SUBJECT);
        UUID piece = feedback();

        record(piece, null, List.of(result.getId(), cited.getId()));

        assertThat(copies.recorded(result.getWorkspaceId(), List.of(piece)).get(piece))
                .extracting(PersonCopyIdentity::subject)
                .containsExactlyInAnyOrder("own-person", "cited-person");

        erase(person());

        assertThat(count("SELECT count(*) FROM result WHERE id=?", other.getId()))
                .isZero();
        assertThat(resultIsKept()).isTrue();
        assertThat(feedbackIsKept(piece)).isTrue();
    }

    /**
     * A person export names another developer's feedback by its keys alone, whatever its copy record says. Feedback
     * whose incomplete record names the person goes with their erasure. The person's own feedback exports in full.
     */
    @Test
    void shouldExportOnlyTheKeysOfFeedbackWhoseIncompleteRecordNamesThePerson() {
        recorded(COMPLETE);
        copied(SUBJECT);
        var other = anotherDevelopersResult();
        detail(other, null, "{\"custody\":" + INCOMPLETE + "}");
        UUID incomplete = feedback(other, other.getAboutAccountId(), "Quote the words of the reviewer.");
        record(other, incomplete, null, List.of(other.getId()));
        UUID complete = feedback(other, other.getAboutAccountId(), "Answer the reviewer's question.");
        record(other, complete, List.of(identity()), List.of(other.getId()));
        UUID own = feedback(result, result.getAboutAccountId(), "Keep the cause of the failure.");
        record(result, own, List.of(), List.of(result.getId()));
        assertThat(copies.recorded(result.getWorkspaceId(), List.of(incomplete)).get(incomplete))
                .as("the record that is not complete names everyone whom a result of the workspace copied")
                .contains(identity());
        var person = account();

        var exported = export(person);

        assertThat(exported.get("feedback"))
                .filteredOn(row -> !row.has("body"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrder(incomplete.toString(), complete.toString());
        assertThat(exported.get("feedback"))
                .filteredOn(row -> row.has("body"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("body").asString()).isEqualTo("Keep the cause of the failure."));
        assertThat(exported.get("feedback"))
                .filteredOn(row -> !row.has("body"))
                .allSatisfy(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        assertThat(exported.toString())
                .doesNotContain("Quote the words of the reviewer.")
                .doesNotContain("Answer the reviewer's question.");

        erase(person);

        assertThat(feedbackIsKept(incomplete)).isFalse();
        assertThat(feedbackIsKept(complete)).isFalse();
    }

    /**
     * A person export names another developer's result, with its problems and review item, by their keys alone, also when
     * the result goes with the person's erasure because its incomplete record names them. The person's own result
     * exports in full.
     */
    @Test
    void shouldExportOnlyTheKeysOfAResultWhoseIncompleteRecordNamesThePerson() {
        recorded(COMPLETE);
        var other = anotherDevelopersResult();
        detail(
                other,
                null,
                "{\"custody\":{\"complete\":false,\"refused\":false,\"repositoryIds\":[],\"sourceJobIds\":[]}}");
        copied(other, SUBJECT);
        var person = account();

        var exported = export(person);

        assertThat(exported.get("result"))
                .filteredOn(
                        row -> row.path("id").asString().equals(other.getId().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        assertThat(exported.get("result"))
                .filteredOn(
                        row -> row.path("id").asString().equals(result.getId().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.has("summary")).isTrue());
        assertThat(exported.get("review_item"))
                .filteredOn(row -> row.path("review_id")
                        .asString()
                        .equals(other.getReviewId().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames())
                        .containsExactlyInAnyOrder("workspace_id", "review_id", "practice_id", "item_id"));

        erase(person);

        assertThat(count("SELECT count(*) FROM result WHERE id=?", other.getId()))
                .isZero();
    }

    @Test
    void shouldKeepThePeopleOfTheReviewWhenAnEarlierTextHasAnIncompleteRecord() {
        var earlier = feedback();
        var later = data.result(data.onOtherWork(scenario), ResultOutcome.MET, Instant.now());
        detail(later, null, "{\"custody\":" + COMPLETE + "}");
        copied(later, SUBJECT);
        var read = new PrivateSources(Set.of(), Set.of(earlier), true);

        // With no result reads, only the earlier text can make this call's record incomplete.
        var copied = Objects.requireNonNull(transactions.execute(status -> copies.privateCall(
                later.getWorkspaceId(),
                later.getReviewId(),
                Objects.requireNonNull(later.getAboutAccountId()),
                read,
                Set.of())));

        assertThat(copied.complete()).isFalse();
        assertThat(copied.people()).containsExactly(identity());
    }

    @Test
    void shouldRefuseAnEarlierTextOfAnotherDeveloperInTheSameWorkspace() {
        var other = anotherDevelopersResult();
        var read = new PrivateSources(Set.of(), Set.of(feedback(other)), true);
        assertEarlierTextUnavailable(read, other.getId());
    }

    @Test
    void shouldRefuseAnEarlierTextThatWasDeletedAfterTheRead() {
        var earlier = feedback();
        var read = new PrivateSources(Set.of(), Set.of(earlier), true);
        assertThat(jdbc.update("DELETE FROM feedback WHERE workspace_id=? AND id=?", result.getWorkspaceId(), earlier))
                .isOne();

        assertEarlierTextUnavailable(read, result.getId());
    }

    private void assertEarlierTextUnavailable(PrivateSources read, UUID cited) {
        long developer = Objects.requireNonNull(result.getAboutAccountId());

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> copies.privateCall(
                        result.getWorkspaceId(), result.getReviewId(), developer, read, Set.of(cited))))
                .isInstanceOfSatisfying(ResponseStatusException.class, refusal -> {
                    assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(refusal.getReason()).isEqualTo("An earlier feedback text is no longer available.");
                });
    }

    @Test
    void shouldRefuseASecondRecordOfTheSameFeedback() {
        UUID feedback = feedback();
        composedFrom(feedback, "another-person");

        assertThatThrownBy(() -> composedFrom(feedback)).isInstanceOf(IllegalStateException.class);
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE feedback_id=?", feedback))
                .isOne();
    }

    /** An upgrade in the middle of an erasure: the previous release froze the result by its job. */
    @Test
    void shouldDeleteEveryFrozenRowWhenThePreviousReleaseSelectedTheResultByItsJob() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        var person = person(job);
        var frozen = new HashMap<>(select(person));
        assertThat(Objects.requireNonNull(frozen.get("result")).rows()).isEmpty();
        String workspace = Long.toString(result.getWorkspaceId());
        frozen.put(
                "result",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                        Map.of("id", result.getId().toString(), "workspace_id", workspace)))));
        frozen.put(
                "review_item",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "workspace_id",
                        workspace,
                        "review_id",
                        result.getReviewId().toString(),
                        "practice_id",
                        Long.toString(result.getPracticeId()),
                        "item_id",
                        Long.toString(result.getItemId()))))));

        eraseInOrder(frozen, person);

        assertThat(resultIsKept()).isFalse();
    }

    /** A NOT_MET result of another developer of the workspace, on other work. */
    private Result anotherDevelopersResult() {
        var work = data.onOtherWork(scenario);
        var developer =
                new Scenario(work.workspace(), data.member(result.getWorkspaceId()), work.practice(), work.item());
        var other = data.result(developer, ResultOutcome.NOT_MET, Instant.now());
        record(other, data.job(other), COMPLETE);
        return other;
    }

    /** The person as the resolver finds them with their account: the developer of {@link #result}. */
    private PersonScope account() {
        return new PersonScope(
                result.getAboutAccountId(),
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), SUBJECT, null)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private PersonCopyIdentity identity() {
        return new PersonCopyIdentity("GITLAB", provider.getServerUrl(), SUBJECT, null);
    }

    /** What a person export holds for each store. */
    private Map<String, List<JsonNode>> export(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(
                        PersonDataContributor::store,
                        store -> Objects.requireNonNull(transactions.execute(
                                status -> PersonDataBundles.records(store, store.select(person), person)))));
    }

    private boolean resultIsKept() {
        return count("SELECT count(*) FROM result WHERE id=?", result.getId()) == 1;
    }

    /** The person as the resolver finds them: their GitLab identity and the jobs whose receipts name them. */
    private PersonScope person(UUID... jobsNamingThem) {
        return new PersonScope(
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), SUBJECT, null)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(jobsNamingThem));
    }

    /**
     * ADR 0184 rule 6: a withdrawal of one revision hides the later ones, so the whole lineage goes (#6157). Both
     * revisions are another developer's feedback, so the export of the person names each of them by its keys alone.
     */
    @Test
    void shouldDeleteTheWholeLineageOfFeedbackThatNamesThePerson() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID naming = feedback();
        composedFrom(naming, SUBJECT);
        UUID later = editOf(naming);
        withdraw(naming);
        UUID other = feedback();
        composedFrom(other);
        var person = person();
        var frozen = select(person);

        assertThat(exported(frozen, person, "feedback"))
                .filteredOn(row -> List.of(naming.toString(), later.toString())
                        .contains(row.path("id").asString()))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));

        eraseInOrder(frozen, person);

        assertThat(feedbackIsKept(naming)).isFalse();
        assertThat(feedbackIsKept(later)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(resultIsKept()).isTrue();
    }

    /** A quiet edit that a review composes after the admission goes with its original, or stops the step for a Resume. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDeleteAnEditThatCameAfterTheAdmissionUnlessACopyOfItMayBeOutside(boolean outside) {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID naming = feedback();
        composedFrom(naming, SUBJECT);
        withdraw(naming);
        var person = person();
        var frozen = select(person);
        UUID late = editOf(naming);
        if (outside) PostgreSQLTestContainer.ownerJdbc().update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,posted_at,external_ref) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'POSTED',now(),now(),'late-edit')
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,posted_at,external_ref)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,posted_at,external_ref FROM sample JOIN stored USING(id)
                """, UUID.randomUUID(), result.getWorkspaceId(), late);

        if (outside) {
            assertThatThrownBy(() -> eraseInOrder(frozen, person)).isInstanceOf(PersonDataSelectionIncomplete.class);
            assertThat(feedbackIsKept(naming))
                    .as("the withdrawal stays in force")
                    .isTrue();
            assertThat(feedbackIsKept(late)).isTrue();
            assertThat(practices.contributors().stream()
                            .filter(store -> store.store().equals("feedback_copy"))
                            .findFirst()
                            .orElseThrow()
                            .externalDeliveries(
                                    Objects.requireNonNull(select(person).get("feedback_copy"))))
                    .as("the Resume asks for the removal of the late copy")
                    .extracting(ExternalDelivery::locator)
                    .containsExactly("late-edit");
            erase(person);
        } else assertThat(eraseInOrder(frozen, person).get("feedback")).isEqualTo(2L);

        assertThat(feedbackIsKept(naming)).isFalse();
        assertThat(feedbackIsKept(late)).isFalse();
    }

    /** A quiet edit of {@code original} whose own record names another person. */
    private UUID editOf(UUID original) {
        UUID id = feedback();
        composedFrom(id, "another-person");
        jdbc.update("UPDATE feedback SET destination='ON_WORK' WHERE id IN (?,?)", id, original);
        jdbc.update(
                "UPDATE feedback SET replaces_id=?,composition=jsonb_build_object('editOf',CAST(? AS text)) WHERE id=?",
                original,
                original.toString(),
                id);
        return id;
    }

    private void withdraw(UUID feedback) {
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,reason,content_digest,decided_at)"
                        + " VALUES(?,?,?,'WITHDRAW','Wrong words.',?,now())",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                feedback,
                "a".repeat(64));
    }

    private List<JsonNode> exported(Map<String, PersonDataSelection> frozen, PersonScope person, String store) {
        return practices.contributors().stream()
                .filter(candidate -> candidate.store().equals(store))
                .findFirst()
                .map(PersonDataCatalog.Store.class::cast)
                .orElseThrow()
                .export(Objects.requireNonNull(frozen.get(store)), person);
    }

    private void recorded(String custody) {
        record(result, job, custody);
    }

    private void record(Result of, UUID producedBy, String custody) {
        detail(of, producedBy, "{\"custody\":" + custody + "}");
    }

    private void detail(Result of, @Nullable UUID producedBy, String detail) {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_item SET job_id=?, detail=CAST(? AS jsonb) WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                producedBy,
                detail,
                of.getWorkspaceId(),
                of.getId()));
    }

    /** A ready receipt of the job that names these people. */
    private void receipt(String dependencies, String... subjects) {
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,'READY',CAST(? AS jsonb))",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                job,
                "{\"dependencies\":\"" + dependencies + "\",\"identities\":["
                        + Arrays.stream(subjects)
                                .map(subject -> "{\"providerType\":\"GITLAB\",\"providerOrigin\":\""
                                        + provider.getServerUrl() + "\",\"subject\":\"" + subject + "\"}")
                                .collect(Collectors.joining(","))
                        + "]}");
    }

    private void copied(String subject) {
        copied(result, subject);
    }

    private void copied(Result by, String subject) {
        jdbc.update(
                """
                INSERT INTO review_item_copied_identity
                    (workspace_id,review_id,practice_id,item_id,provider_type,provider_origin,subject,team_id)
                VALUES (?,?,?,?,'GITLAB',?,?,NULL)
                """,
                by.getWorkspaceId(),
                by.getReviewId(),
                by.getPracticeId(),
                by.getItemId(),
                provider.getServerUrl(),
                subject);
    }

    /** A copy record of the result that names the person without their words or changes. */
    private void named(Result by) {
        copied(by, SUBJECT);
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_item_copied_identity SET only_named=true WHERE workspace_id=? AND review_id=?",
                by.getWorkspaceId(),
                by.getReviewId()));
    }

    /** The person with their provider profile and the names that the resolver reads from it. */
    private PersonScope mirrored(String login, String name) {
        long user = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO "user"(native_id,provider_id,login,name,avatar_url,html_url,type)
                VALUES (?,?,?,?,'','','USER') RETURNING id
                """, Long.class, Long.valueOf(SUBJECT), provider.getId(), login, name));
        return new PersonScope(
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), SUBJECT, null)),
                List.of(user),
                List.of(login, name));
    }

    private UUID feedback() {
        return feedback(result);
    }

    /** Feedback of the result's review for its developer that cites the result. */
    private UUID feedback(Result of) {
        return feedback(of, of.getAboutAccountId(), "Keep the cause.");
    }

    private UUID feedback(Result of, @Nullable Long developer, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE','READY',?,?)",
                id,
                of.getWorkspaceId(),
                of.getReviewId(),
                of.getItemId(),
                of.getItemId(),
                of.getWorkspaceId(),
                developer,
                body,
                Timestamp.from(Instant.now()));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                of.getWorkspaceId(),
                id,
                of.getId(),
                developer);
        return id;
    }

    /** The feedback's own complete copy record, as the preparation writes it. */
    private void composedFrom(UUID feedback, String... subjects) {
        record(
                feedback,
                Arrays.stream(subjects)
                        .map(subject -> new PersonCopyIdentity("GITLAB", provider.getServerUrl(), subject, null))
                        .toList(),
                List.of(result.getId()));
    }

    /** The copy record of feedback whose composition knows its {@code people}, or does not know them when null. */
    private void record(UUID feedback, @Nullable List<PersonCopyIdentity> people, List<UUID> cited) {
        record(result, feedback, people, cited);
    }

    private void record(Result of, UUID feedback, @Nullable List<PersonCopyIdentity> people, List<UUID> cited) {
        transactions.executeWithoutResult(status -> copies.record(
                pieces.findByIdAndWorkspaceId(feedback, of.getWorkspaceId()).orElseThrow(),
                copies.of(of.getWorkspaceId(), of.getReviewId(), people, cited)));
    }

    private boolean feedbackIsKept(UUID feedback) {
        return count("SELECT count(*) FROM feedback WHERE id=?", feedback) == 1;
    }

    /** Writes rows that only an earlier release or the admission writes, past the triggers that guard them. */
    private void asOwnerOfHistory(Runnable write) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            write.run();
        });
    }

    private void erase(PersonScope person) {
        eraseInOrder(select(person), person);
    }

    private Map<String, PersonDataSelection> select(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(person)));
    }

    /** Erases each store in its order and in its own transaction, as the request's steps do. */
    private Map<String, Long> eraseInOrder(Map<String, PersonDataSelection> frozen, PersonScope person) {
        Map<String, Long> erased = new HashMap<>();
        practices.contributors().stream()
                .sorted(Comparator.comparingInt(store -> TestDataOwner.position(store.store())))
                .forEach(store -> erased.put(
                        store.store(),
                        Objects.requireNonNull(transactions.execute(
                                status -> store.erase(Objects.requireNonNull(frozen.get(store.store())), person)))));
        return erased;
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
