package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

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
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopiedIdentities;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewPeoplePersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.check.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Which checks of another developer a person's erasure deletes (#6506). Each record's own rows decide, at any age. A
 * check whose own copy record is complete goes only when that record names the person. The receipt of its job can name
 * them too, because the job read more after the check was admitted; then only the feedback whose record names them
 * goes. A record that is not complete names everyone whose words its check or feedback may hold.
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
    private FeedbackCopiedIdentities copies;

    @Autowired
    private CheckSourceAuthorization authorization;

    @Autowired
    private ReviewPeoplePersonDataCatalog quotes;

    @Autowired
    private EvidenceRepository storedQuotes;

    @Autowired
    private FindingRepository findings;

    @Autowired
    private ProblemRepository storedProblems;

    @Autowired
    private OwnerScope owners;

    private static final String COMPLETE = "{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[]}";
    private static final String INCOMPLETE =
            "{\"complete\":false,\"refused\":false,\"repositoryIds\":[],\"sourceJobIds\":[]}";

    private Scenario scenario;
    private IdentityProvider provider;
    private ReviewCheck check;
    private UUID job;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://copied-words.example"));
        scenario = data.scenario(DefinitionTestFixtures.definition());
        check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)));
        job = UUID.randomUUID();
    }

    @Test
    void shouldKeepAResultWhoseOwnRecordDoesNotNameThePersonWhenItsJobReadThemLater() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");

        erase(person(job));

        assertThat(checkIsKept()).isTrue();
        assertThat(count(
                        "SELECT count(*) FROM review_item WHERE (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                        check.getId()))
                .as("the review item that holds the check's copy record")
                .isOne();
    }

    @Test
    void shouldKeepAResultWhoseCompleteRecordOnlyListsAJobThatCopiedThePerson() {
        UUID source = UUID.randomUUID();
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\",\"" + source + "\"]}");

        erase(person(source));

        assertThat(checkIsKept()).isTrue();
    }

    @Test
    void shouldDeleteAResultWhoseOwnRecordNamesThePersonWhenNoReceiptDoes() {
        recorded(COMPLETE);
        copied(SUBJECT);
        UUID feedback = feedback();

        erase(person());

        assertThat(checkIsKept()).isFalse();
        assertThat(count("SELECT count(*) FROM review_item WHERE review_id=?", check.getReviewId()))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
    }

    /** No record names the person, so the request names the check itself. */
    @Test
    void shouldDeleteAResultThatTheRequestNamesWithItsFeedbackAndKeepTheOthers() {
        recorded(COMPLETE);
        copied("another-person");
        UUID feedback = feedback();
        var other = anotherDevelopersCheck();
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
                List.of(check.getId()));
        var frozen = select(person);

        eraseInOrder(frozen, person);
        eraseInOrder(frozen, person);

        assertThat(checkIsKept()).isFalse();
        assertThat(count(
                        "SELECT count(*) FROM review_item WHERE (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                        check.getId()))
                .isZero();
        assertThat(feedbackIsKept(feedback)).isFalse();
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", other.getId()))
                .isOne();
    }

    @Test
    void shouldKeepAnotherResultOfTheJobWhoseResultCopiedThePerson() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        copied("another-person");
        var copying = data.check(data.onOtherWork(scenario), CheckOutcome.MET, Instant.now());
        record(copying, job, "{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        copied(copying, SUBJECT);

        erase(person());

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", copying.getId()))
                .isZero();
        assertThat(checkIsKept()).isTrue();
    }

    /** The job is gone, and the check's own rows still name the person. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"custody\":{\"complete\":false,\"refused\":false,\"repositoryIds\":[],\"sourceJobIds\":[]}}",
                "{\"custody\":{\"complete\":false,\"refused\":true,\"repositoryIds\":[],\"sourceJobIds\":[]}}"
            })
    void shouldDeleteAResultWithoutACompleteRecordWhoseOwnRowsNameThePerson(String detail) {
        detail(check, null, detail);
        copied(SUBJECT);

        erase(person());

        assertThat(checkIsKept()).isFalse();
    }

    @Test
    void shouldKeepAResultWithoutACompleteRecordWhenOnlyAJobBehindItNamesThePerson() {
        UUID source = UUID.randomUUID();
        recorded("{\"complete\":false,\"repositoryIds\":[],\"sourceJobIds\":[\"" + source + "\"]}");
        copied("another-person");

        erase(person(job, source));

        assertThat(checkIsKept()).isTrue();
    }

    @Test
    void shouldDeleteAResultFromBeforeTheCurrentResultModelWhenItsReviewCopiedThePerson() {
        recorded(COMPLETE);
        asOwnerOfHistory(() -> jdbc.update("UPDATE review_check SET evidence_version=0 WHERE id=?", check.getId()));

        erase(person(check.getReviewId()));

        assertThat(checkIsKept()).isFalse();
    }

    @Test
    void shouldKeepFeedbackWhoseOwnRecordDoesNotNameThePersonWhenItsJobReadThem() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID feedback = feedback();
        composedFrom(feedback, "another-person");

        erase(person(job));

        assertThat(checkIsKept()).isTrue();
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

        assertThat(checkIsKept()).isTrue();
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
                .as("the check step deletes the feedback that the selection does not name")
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
                check.getWorkspaceId(),
                check.getWorkspaceId(),
                feedback.toString(),
                check.getAboutAccountId());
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

    /** A merger or an assignee wrote nothing there, so the developer keeps the check and its feedback (#7709). */
    @ParameterizedTest
    @MethodSource("namesOutsideTheWords")
    void shouldKeepAResultAndFeedbackThatOnlyNameThePerson(BiFunction<ReviewCheck, UUID, String> login) {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        named(check);
        // The sequence starts low, and a digit of a low id is also in the words of the fixture.
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_check SET practice_version_id=? WHERE id=?", PRACTICE_VERSION_ID, check.getId()));
        UUID feedback = feedback();
        record(feedback, false, identity().named());
        fileNote(feedback, "Ask the maintainer before you merge.");
        assertThat(copies.recorded(check.getWorkspaceId(), List.of(feedback)).get(feedback))
                .containsExactly(identity().named());
        var person = mirrored(login.apply(check, feedback), "Erika Muster");

        var exported = export(person);
        assertThat(exported.get("feedback"))
                .noneMatch(row -> row.path("id").asString().equals(feedback.toString()));
        assertThat(exported.get("review_check"))
                .noneMatch(row -> row.path("id").asString().equals(check.getId().toString()));
        erase(person);

        assertThat(checkIsKept()).isTrue();
        assertThat(feedbackIsKept(feedback)).isTrue();
        assertThat(count("SELECT count(*) FROM review_item_copied_identity WHERE subject=?", SUBJECT))
                .as("the record names the erased person no more")
                .isZero();
        var custody = authorization.custody(check.facts());
        assertThat(custody.complete())
                .as("a reader still accepts the copy record")
                .isTrue();
        assertThat(custody.refused()).isFalse();
        assertThat(custody.copiedIdentities()).isEmpty();
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE subject=?", SUBJECT))
                .isZero();
    }

    static Stream<Named<BiFunction<ReviewCheck, UUID, String>>> namesOutsideTheWords() {
        return Stream.of(
                outside("no place", "merger-login"),
                outside("the tool of the item", "tool"),
                outside("the kind of the item", "pull_request"),
                outside("a column of the check", "example_note"),
                outside("a column of the finding", "next_step"),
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
                        "a part of the id of the check",
                        (of, feedback) -> of.getId().toString().substring(9, 13)),
                Named.of(
                        "a part of the id of the feedback",
                        (of, feedback) -> feedback.toString().substring(9, 13)));
    }

    private static Named<BiFunction<ReviewCheck, UUID, String>> outside(String place, String login) {
        return Named.of(place, (of, feedback) -> login);
    }

    /** A place for words. {@code path} leads to it in a JSON column, and {@code value} is then JSON. */
    private record Words(
            String table, String column, @Nullable String path, String value) {}

    /** At least one case for each searched column. {@link #shouldSearchEachTextColumnOrNameItAsUnsearched} reads the columns. */
    static Stream<Words> searchedWords() {
        return Stream.of(
                new Words("review_check", "summary", null, "Ask merger-login."),
                new Words("review_check", "explanation", null, "The change is merger-logins work."),
                new Words(
                        "review_check",
                        "warrants",
                        "{openQuestions}",
                        "[{\"openQuestion\":\"Did merger-login see it?\"}]"),
                new Words("review_check", "example_note", null, "_merger-login_"),
                new Words("review_check", "facts", "{read}", "[{\"source\":\"thread\",\"missed\":[\"merger-login\"]}]"),
                new Words("problem", "key", null, "key:ask-merger-login"),
                new Words("finding", "statement", null, "Ask merger-login."),
                new Words("finding", "explanation", null, "Ask\nErika\r\nMuster."),
                new Words("finding", "basis", "{explanation}", "\"The change is Erika Musters work.\""),
                new Words("finding", "next_step", null, "Ask _merger-login_."),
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
                new Words("feedback_copy", "body", null, "Ask Erika Muster before you merge."));
    }

    @ParameterizedTest
    @MethodSource("searchedWords")
    void shouldSelectAResultOrFeedbackThatOnlyNamesThePersonWhenAnyStoredTextRepeatsTheirName(Words words) {
        recorded(COMPLETE);
        named(check);
        UUID feedback = feedback();
        record(feedback, true, identity().named());
        fileNote(feedback, "Ask the maintainer before you merge.");
        boolean ofCheck =
                Set.of("review_check", "problem", "finding", "evidence").contains(words.table());
        asOwnerOfHistory(() -> assertThat(jdbc.update(
                        "UPDATE " + words.table() + " SET " + words.column() + "="
                                + (words.path() == null
                                        ? "?"
                                        : "jsonb_set(COALESCE(" + words.column() + ",'{}'),'" + words.path()
                                                + "',CAST(? AS jsonb))")
                                + " WHERE "
                                + switch (words.table()) {
                                    case "problem" -> "id=(SELECT problem_id FROM finding WHERE check_id=?)";
                                    case "finding" -> "check_id=?";
                                    case "evidence" -> "ordinal=0 AND check_id=?";
                                    case "feedback_copy" -> "kind='FILE_NOTE' AND feedback_id=?";
                                    default -> "id=?";
                                },
                        words.value(),
                        switch (words.table()) {
                            case "review_check", "problem", "finding", "evidence" -> check.getId();
                            default -> feedback;
                        }))
                .isOne());
        // The profile and the text can space a name in different ways.
        var person = mirrored("merger-login", "Erika  Muster");

        var exported = export(person);
        assertThat(exported.get("review_check")).hasSize(ofCheck ? 1 : 0);
        // The feedback rests on the check and goes with it.
        assertThat(exported.get("feedback"))
                .extracting(row -> row.path("id").asString())
                .containsExactly(feedback.toString());
        erase(person);

        assertThat(checkIsKept()).isEqualTo(!ofCheck);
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
    void shouldKeepTheItemKindSeparateFromTheWordsOfTheCheck() {
        recorded(COMPLETE);
        named(check);
        var other = anotherDevelopersCheck();
        named(other);
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_check SET summary='Ask pull_request before merging.' WHERE id=?", other.getId()));
        var own = export(account());
        for (String store : List.of("review_check", "review_item")) {
            assertThat(own.get(store))
                    .filteredOn(row -> row.has("item_kind"))
                    .singleElement()
                    .satisfies(
                            row -> assertThat(row.path("item_kind").asString()).isEqualTo("scm.pull_request"));
        }
        var person = mirrored("pull_request", "Erika Muster");
        assertThat(export(person).get("review_check")).singleElement().satisfies(row -> {
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id");
            assertThat(row.path("id").asString()).isEqualTo(other.getId().toString());
        });
        erase(person);
        assertThat(checkIsKept()).isTrue();
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", other.getId()))
                .isZero();
    }

    @Test
    void shouldNameNoWriterOfAQuoteInTheExportOfACheck() {
        wrote(check, "check_id=?", List.of("another-person"), 987_654_321L);

        assertThat(export(account()).get("review_check"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("evidence"))
                        .hasSizeGreaterThan(1)
                        .allSatisfy(quote -> {
                            assertThat(quote.path("quote").isString()).isTrue();
                            assertThat(quote.propertyNames()).doesNotContain("writer_keys", "writer_account_ids");
                        }));
    }

    @Test
    void shouldExportWhenAndWhyAnEarlierReleaseEndedTheCheck() {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_check SET ended_at=recorded_at, end_reason='WORK_CHANGED' WHERE id=?", check.getId()));

        assertThat(export(account()).get("review_check")).singleElement().satisfies(row -> {
            assertThat(row.path("end_reason").asString()).isEqualTo("WORK_CHANGED");
            assertThat(row.path("ended_at")).isEqualTo(row.path("recorded_at"));
        });
    }

    /** The erasure deletes the newer check, because it copied the person. The older one is about somebody else. */
    @Test
    void shouldKeepAResultReplacedWhenTheErasureDeletesTheNewerOne() {
        recorded(COMPLETE);
        var newer = data.check(scenario, CheckOutcome.MET, Instant.now());
        record(newer, UUID.randomUUID(), COMPLETE);
        copied(newer, SUBJECT);
        String replaced = "SELECT count(*) FROM review_check r WHERE r.id=? AND " + CheckRepository.REPLACED;
        assertThat(count(replaced, check.getId())).isOne();

        erase(person());

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", newer.getId()))
                .isZero();
        assertThat(count(replaced, check.getId())).isOne();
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
        var elsewhere = data.check(
                data.inAnotherWorkspace(scenario),
                CheckOutcome.NOT_MET,
                Instant.now().minus(Duration.ofHours(1)));
        for (var each : List.of(check, elsewhere)) {
            wrote(each, "problem_id IS NOT NULL AND check_id=?", List.of("another-person", SUBJECT), WRITER_ACCOUNT);
            wrote(each, "problem_id IS NULL AND check_id=?", List.of("another-person"), 987_654_321L);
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
                        "SELECT count(*) FROM evidence WHERE problem_id IS NOT NULL AND check_id=? AND digest IS NOT NULL"
                                + " AND num_nonnulls(quote,writer_keys,writer_account_ids)=0",
                        check.getId()))
                .as("the row and its digest stay without the words and the writers")
                .isOne();
        assertThat(count(
                        "SELECT count(*) FROM evidence WHERE problem_id IS NULL AND check_id=? AND quote IS NOT NULL",
                        check.getId()))
                .as("the quote of somebody else stays")
                .isOne();
        assertThat(store.select(person).rows()).isEmpty();
    }

    /** The row security of these tables limits a bound workspace. Without one, each read names the workspace itself. */
    @Test
    void shouldReadTheQuotesAndProblemsOfAResultOnlyInItsWorkspace() {
        var elsewhere = data.check(data.inAnotherWorkspace(scenario), CheckOutcome.NOT_MET, Instant.now());
        var ids = List.of(check.getId(), elsewhere.getId());
        var problems = jdbc.query(
                "SELECT problem_id FROM finding WHERE check_id IN (?,?)",
                (row, number) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                ids.toArray());
        long workspace = Objects.requireNonNull(scenario.workspace().getId());

        assertThat(findings.findByWorkspaceIdAndCheckIdIn(workspace, ids))
                .isNotEmpty()
                .allSatisfy(finding -> assertThat(finding.getCheckId()).isEqualTo(check.getId()));
        assertThat(storedQuotes.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspace, ids))
                .isNotEmpty()
                .allSatisfy(quote -> assertThat(quote.getCheckId()).isEqualTo(check.getId()));
        assertThat(storedProblems.findByWorkspaceIdAndIdIn(workspace, problems))
                .isNotEmpty()
                .allSatisfy(problem -> assertThat(problem.getWorkspaceId()).isEqualTo(workspace));
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            for (String table : List.of("problem", "finding", "evidence"))
                assertThat(jdbc.queryForList("SELECT DISTINCT workspace_id FROM " + table, Long.class))
                        .as(table)
                        .containsExactly(workspace);
            assertThat(jdbc.update("UPDATE evidence SET quote=NULL WHERE check_id=?", elsewhere.getId()))
                    .as("a write in another workspace")
                    .isZero();
        });
    }

    private void wrote(ReviewCheck of, String quotesOfCheck, List<String> subjects, long account) {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE evidence SET writer_keys=string_to_array(?,','), writer_account_ids=ARRAY[?::bigint] WHERE "
                        + quotesOfCheck,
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
        named(check);
        copied(SUBJECT);

        erase(mirrored("merger-login", "Erika Muster"));

        assertThat(checkIsKept()).isFalse();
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
        named(check);
        var other = anotherDevelopersCheck();
        named(other);
        asOwnerOfHistory(() -> {
            jdbc.update("UPDATE review_check SET summary=? WHERE id=?", text, check.getId());
            jdbc.update("UPDATE finding SET explanation=? WHERE check_id=?", text, other.getId());
        });

        erase(mirrored("merger-login", "Erika \"Eri\" Muster (she)"));

        assertThat(checkIsKept()).isFalse();
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", other.getId()))
                .as("the check whose words about a problem repeat the name")
                .isZero();
        assertThat(count("SELECT count(*) FROM review_item WHERE review_id=?", check.getReviewId())
                        + count("SELECT count(*) FROM review_item WHERE review_id=?", other.getReviewId()))
                .as("the review items go with their checks")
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
        var recorded = anotherDevelopersCheck();
        var elsewhere =
                data.check(data.scenario(DefinitionTestFixtures.definition()), CheckOutcome.NOT_MET, Instant.now());
        for (var each : List.of(check, recorded, elsewhere))
            asOwnerOfHistory(() -> assertThat(jdbc.update(
                            "UPDATE evidence SET quote=? WHERE ordinal=0 AND check_id=?", quote, each.getId()))
                    .isOne());
        var person = sourcesOf(mirrored("merger-login", "Erika Muster"), tookPart);

        assertThat(export(person).get("review_check"))
                .hasSize(kept ? 0 : 1)
                .allSatisfy(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        erase(person);

        assertThat(checkIsKept()).isEqualTo(kept);
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", recorded.getId()))
                .as("the check whose complete record does not name the person")
                .isOne();
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", elsewhere.getId()))
                .as("the check of a workspace where the person was not active")
                .isOne();
    }

    @Test
    void shouldDeleteFeedbackWithoutACompleteRecordOnlyWhenItNamesThePerson() {
        UUID naming = feedback(check, check.getAboutAccountId(), "Ask Erika Muster before you merge.");
        UUID other = feedback();

        erase(sourcesOf(mirrored("merger-login", "Erika Muster"), false));

        assertThat(checkIsKept()).isTrue();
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
                """, trial.toString(), check.getReviewId());
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).* FROM review_practice p WHERE p.review_id = ?
                """, trial.toString(), check.getReviewId());
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'state', 'TRIED', 'job_id', NULL, 'detail', NULL))).*
                  FROM review_item m WHERE m.review_id = ?
                """, trial.toString(), check.getReviewId());

        erase(sourcesOf(person(), tookPart));

        assertThat(count("SELECT count(*) FROM review WHERE report IS NULL AND id=?", trial))
                .isEqualTo(tookPart ? 1 : 0);
    }

    /** The person took part in the work of {@link #check}, or in other work of its workspace. */
    private PersonScope sourcesOf(PersonScope person, boolean tookPart) {
        var work = tookPart ? scenario : data.onOtherWork(scenario);
        return person.withSources(
                List.of(), List.of(), List.of(Objects.requireNonNull(work.item().getSourceId())));
    }

    @Test
    void shouldKeepAResultWhoseTextHoldsTheNameOnlyInsideAnotherWord() {
        recorded(COMPLETE);
        named(check);
        asOwnerOfHistory(() ->
                jdbc.update("UPDATE review_check SET summary='The annotation is missing.' WHERE id=?", check.getId()));

        erase(mirrored("anno", "Tati"));

        assertThat(checkIsKept()).isTrue();
    }

    @Test
    void shouldDeleteOnlyTheFeedbackThatRepeatsTheNameOfAPersonWhomItOnlyNames() {
        recorded(COMPLETE);
        named(check);
        UUID repeating = feedback(check, check.getAboutAccountId(), "Ask Erika Muster before you merge.");
        record(repeating, true, identity().named());
        UUID other = feedback();
        record(other, true, identity().named());

        var person = mirrored("tool", "Erika Muster");
        assertThat(export(person).get("feedback"))
                .extracting(row -> row.path("id").asString())
                .containsExactly(repeating.toString());
        erase(person);

        assertThat(checkIsKept()).isTrue();
        assertThat(feedbackIsKept(repeating)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
    }

    /** A note keeps its words in the copy alone. */
    @Test
    void shouldDeleteFeedbackWhoseNoteRepeatsTheName() {
        recorded(COMPLETE);
        UUID note = feedback();
        UUID other = feedback();
        for (UUID each : List.of(note, other)) record(each, true, identity().named());
        fileNote(note, "Ask Erika Muster before you merge.");
        fileNote(other, "Ask the maintainer before you merge.");

        erase(mirrored("merger-login", "Erika Muster"));

        assertThat(feedbackIsKept(note)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(checkIsKept()).isTrue();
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
                """, UUID.randomUUID(), check.getWorkspaceId(), feedback, body);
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
        UUID repeating = feedback(check, check.getAboutAccountId(), "Ask merger-login before you merge.");
        record(repeating, true, identity().named());
        UUID other = feedback();
        record(other, true, identity().named());

        eraseInOrder(frozen, person);

        assertThat(feedbackIsKept(repeating)).isFalse();
        assertThat(feedbackIsKept(other)).isTrue();
        assertThat(count("SELECT count(*) FROM feedback_copied_identity WHERE subject=?", SUBJECT))
                .isZero();
    }

    /** The check step ran before this feedback came, so the row with words must stay for another erasure to find. */
    @Test
    void shouldKeepTheRowOfFeedbackWithWordsThatCameAfterTheStepThatDeletesIt() {
        recorded(COMPLETE);
        var person = person();
        var frozen = Objects.requireNonNull(select(person).get("feedback_copied_identity"));
        UUID late = feedback();
        composedFrom(late, SUBJECT);
        UUID named = feedback();
        record(named, true, identity().named());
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

    /** Without a complete record nothing tells whether the piece holds the words of a person whom a check names. */
    @Test
    void shouldDeleteFeedbackOfAnIncompleteRecordAlsoWhenAnotherResultOnlyNamesThePerson() {
        recorded(INCOMPLETE);
        named(anotherDevelopersCheck());
        UUID feedback = feedback();
        record(feedback, false, identity());

        erase(mirrored("merger-login", "Erika Muster"));

        assertThat(checkIsKept()).isTrue();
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
        assertThat(erased.get("review_check")).isOne();
    }

    @Test
    void shouldKeepFeedbackWithoutACompleteRecordWhenOnlyItsJobNamesThePerson() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        UUID feedback = feedback();
        record(feedback, false);

        erase(person(job));

        assertThat(checkIsKept()).isTrue();
        assertThat(feedbackIsKept(feedback)).isTrue();
    }

    /** Why the records of the checks behind a piece do not tell everyone whose words they copied. */
    enum Untold {
        OWN_INCOMPLETE,
        OWN_ERASED,
        CITED_INCOMPLETE,
        CITED_ERASED
    }

    /** The piece can hold words of anybody, so an earlier release named everyone whom a check of the workspace copied. */
    @ParameterizedTest
    @EnumSource(Untold.class)
    void shouldDeleteFeedbackWhoseIncompleteRecordNamesThePersonWhateverItsResultsRecord(Untold untold) {
        recorded(untold == Untold.OWN_INCOMPLETE ? INCOMPLETE : COMPLETE);
        var cited = anotherDevelopersCheck();
        if (untold == Untold.CITED_INCOMPLETE) detail(cited, null, "{\"custody\":" + INCOMPLETE + "}");
        copied(anotherDevelopersCheck(), SUBJECT);
        if (untold == Untold.OWN_ERASED) eraseReviewItem(check);
        if (untold == Untold.CITED_ERASED) eraseReviewItem(cited);
        UUID piece = feedback();
        record(piece, false, identity());

        erase(person());

        assertThat(feedbackIsKept(piece)).isFalse();
    }

    /** As an erasure does it: the review item goes in a step before its check. */
    private void eraseReviewItem(ReviewCheck of) {
        asOwnerOfHistory(() -> {
            for (String table : List.of("review_item_copied_identity", "review_item"))
                jdbc.update(
                        "DELETE FROM " + table + " WHERE workspace_id=? AND review_id=?",
                        of.getWorkspaceId(),
                        of.getReviewId());
        });
    }

    /** A review of the runtime has no job, and retention deletes the job of an earlier review before its check. */
    @Test
    void shouldKeepFeedbackWhoseRecordNamesOnlyThePeopleOfItsOwnChecks() {
        detail(check, null, "{\"custody\":" + COMPLETE + "}");
        copied("own-person");
        var cited = anotherDevelopersCheck();
        copied(cited, "cited-person");
        var other = anotherDevelopersCheck();
        copied(other, SUBJECT);
        UUID piece = feedback();

        record(piece, false, identity("own-person"), identity("cited-person"));

        erase(person());

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", other.getId()))
                .isZero();
        assertThat(checkIsKept()).isTrue();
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
        var other = anotherDevelopersCheck();
        detail(other, null, "{\"custody\":" + INCOMPLETE + "}");
        UUID incomplete = feedback(other, other.getAboutAccountId(), "Quote the words of the reviewer.");
        record(incomplete, false, identity());
        UUID complete = feedback(other, other.getAboutAccountId(), "Answer the reviewer's question.");
        record(complete, true, identity());
        UUID own = feedback(check, check.getAboutAccountId(), "Keep the cause of the failure.");
        record(own, true);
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
     * A person export names another developer's check, with its problems and review item, by their keys alone, also when
     * the check goes with the person's erasure because its incomplete record names them. The person's own check
     * exports in full.
     */
    @Test
    void shouldExportOnlyTheKeysOfAResultWhoseIncompleteRecordNamesThePerson() {
        recorded(COMPLETE);
        var other = anotherDevelopersCheck();
        detail(
                other,
                null,
                "{\"custody\":{\"complete\":false,\"refused\":false,\"repositoryIds\":[],\"sourceJobIds\":[]}}");
        copied(other, SUBJECT);
        var person = account();

        var exported = export(person);

        assertThat(exported.get("review_check"))
                .filteredOn(
                        row -> row.path("id").asString().equals(other.getId().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        assertThat(exported.get("review_check"))
                .filteredOn(
                        row -> row.path("id").asString().equals(check.getId().toString()))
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

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", other.getId()))
                .isZero();
    }

    /** An upgrade in the middle of an erasure: the previous release froze the check by its job. */
    @Test
    void shouldDeleteEveryFrozenRowWhenThePreviousReleaseSelectedTheResultByItsJob() {
        recorded("{\"complete\":true,\"repositoryIds\":[],\"sourceJobIds\":[\"" + job + "\"]}");
        var person = person(job);
        var frozen = new HashMap<>(select(person));
        assertThat(Objects.requireNonNull(frozen.get("review_check")).rows()).isEmpty();
        String workspace = Long.toString(check.getWorkspaceId());
        frozen.put(
                "review_check",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                        Map.of("id", check.getId().toString(), "workspace_id", workspace)))));
        frozen.put(
                "review_item",
                new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                        "workspace_id",
                        workspace,
                        "review_id",
                        check.getReviewId().toString(),
                        "practice_id",
                        Long.toString(check.getPracticeId()),
                        "item_id",
                        Long.toString(check.getItemId()))))));

        eraseInOrder(frozen, person);

        assertThat(checkIsKept()).isFalse();
    }

    /** A NOT_MET check of another developer of the workspace, on other work. */
    private ReviewCheck anotherDevelopersCheck() {
        var work = data.onOtherWork(scenario);
        var developer =
                new Scenario(work.workspace(), data.member(check.getWorkspaceId()), work.practice(), work.item());
        var other = data.check(developer, CheckOutcome.NOT_MET, Instant.now());
        record(other, UUID.randomUUID(), COMPLETE);
        return other;
    }

    /** The person as the resolver finds them with their account: the developer of {@link #check}. */
    private PersonScope account() {
        return new PersonScope(
                check.getAboutAccountId(),
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), SUBJECT, null)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private PersonCopyIdentity identity() {
        return identity(SUBJECT);
    }

    private PersonCopyIdentity identity(String subject) {
        return new PersonCopyIdentity("GITLAB", provider.getServerUrl(), subject, null);
    }

    /** What a person export holds for each store. */
    private Map<String, List<JsonNode>> export(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(
                        PersonDataContributor::store,
                        store -> Objects.requireNonNull(transactions.execute(
                                status -> PersonDataBundles.records(store, store.select(person), person)))));
    }

    private boolean checkIsKept() {
        return count("SELECT count(*) FROM review_check WHERE id=?", check.getId()) == 1;
    }

    /** The person as the resolver finds them: their GitLab identity and the earlier jobs that copied their words. */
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
        assertThat(checkIsKept()).isTrue();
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
                """, UUID.randomUUID(), check.getWorkspaceId(), late);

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
                check.getWorkspaceId(),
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
        record(check, job, custody);
    }

    private void record(ReviewCheck of, UUID producedBy, String custody) {
        detail(of, producedBy, "{\"custody\":" + custody + "}");
    }

    private void detail(ReviewCheck of, @Nullable UUID producedBy, String detail) {
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE review_item SET job_id=?, detail=CAST(? AS jsonb) WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                producedBy,
                detail,
                of.getWorkspaceId(),
                of.getId()));
    }

    private void copied(String subject) {
        copied(check, subject);
    }

    private void copied(ReviewCheck by, String subject) {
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

    /** A copy record of the check that names the person without their words or changes. */
    private void named(ReviewCheck by) {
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
        return feedback(check);
    }

    /** Feedback of the check's review for its developer that cites the check. */
    private UUID feedback(ReviewCheck of) {
        return feedback(of, of.getAboutAccountId(), "Keep the cause.");
    }

    private UUID feedback(ReviewCheck of, @Nullable Long developer, String body) {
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
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                of.getWorkspaceId(),
                id,
                of.getId(),
                developer);
        return id;
    }

    /** The feedback's own complete copy record, as an earlier release wrote it. */
    private void composedFrom(UUID feedback, String... subjects) {
        record(feedback, true, Arrays.stream(subjects).map(this::identity).toArray(PersonCopyIdentity[]::new));
    }

    /** The feedback's own copy record. One that is not complete names everyone whose words the feedback may contain. */
    private void record(UUID feedback, boolean complete, PersonCopyIdentity... people) {
        for (var person : people)
            assertThat(jdbc.update(
                            "INSERT INTO feedback_copied_identity(workspace_id,feedback_id,provider_type,provider_origin,"
                                    + "subject,team_id,only_named) SELECT workspace_id,id,?,?,?,?,? FROM feedback WHERE id=?",
                            person.providerType(),
                            person.providerOrigin(),
                            person.subject(),
                            person.teamId(),
                            person.onlyNamed(),
                            feedback))
                    .isOne();
        jdbc.update("UPDATE feedback SET copied_identities_recorded=? WHERE id=?", complete, feedback);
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
