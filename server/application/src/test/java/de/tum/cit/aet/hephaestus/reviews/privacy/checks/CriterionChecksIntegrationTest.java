package de.tum.cit.aet.hephaestus.reviews.privacy.checks;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerText;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.Correction;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingNewsRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Left;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Output;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Requirement;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.About;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.News;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords.Words;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWriters;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsDecided;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Ended;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.OwnCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Quote;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Said;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerOptionDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeAbout;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDecision;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.EarlierAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingState;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NewerFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NotCheckedDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NotCheckedReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.RecordedCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.OpenFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.QuestionCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.QuestionCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.ReviewedEntryDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Status;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Summary;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Course;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Disagreement;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Problem;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Written;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionNotMet;
import de.tum.cit.aet.hephaestus.reviews.disputes.ReviewDisputes;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeDecisionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeDecisionRequestDTO.CorrectAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingVersions;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewAnswersService;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.AnswerChange;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.FindingChange;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.ReviewPeoplePersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ActivityAnswerAssertions;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@OwnerScope.StoredOwnerOperation
class CriterionChecksIntegrationTest extends BaseIntegrationTest {
    private static final Place FIRST = new Place("comment", "1");
    private static final Place SECOND = new Place("comment", "2");
    private static final String CRITERIA = """
        {"name":"Review comments","reads":[{"partType":"comment","required":true}],"criteria":[
          {"key":"comment-clarity","question":"Does the comment say what to change?",
           "expectation":"A comment says what to change.","instructions":"Judge the comment.",
           "subject":"comment","responsible":{"scope":"SUBJECT","role":"author"},
           "basis":[{"kind":"PRACTICE","practice":"the-practice"}],"learning":["the-practice"],"form":"RUBRIC","options":[
             {"key":"unclear","label":"Unclear","description":"It does not.","interpretation":"NOT_MET"},
             {"key":"clear","label":"Clear","description":"It does.","interpretation":"MET"}]}]}
        """;

    @Autowired
    private CriterionChecks checks;

    @Autowired
    private ReviewAdmission admission;

    @Autowired
    private FindingVersions versions;

    @Autowired
    private ReviewDisputes disputes;

    @Autowired
    private FindingNewsRepository findingNews;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private PersonDataCopyFence fence;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final Instant start = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
    /** When the next answer was given. A stored Check never changes, so an old one is stored as an old one. */
    private Instant answered = start;

    private Scenario scenario;
    private long workspace;
    private long account;
    private PublishedCriteria.Published workflow;
    private long practice;
    private long ada;
    private long ben;
    private final Map<Place, String> text = new HashMap<>();

    @BeforeEach
    void publish() {
        enter(data.scenario());
        text.put(FIRST, "Fix this.");
        text.put(SECOND, "Return early.");
    }

    /** Publishes the Workflow in this workspace. What follows happens there. */
    private void enter(Scenario next) {
        scenario = next;
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        practice = published.practice(workspace, scenario.practice().key(), "Say what to change.");
        workflow = published.publish(
                workspace,
                "review-comments",
                1,
                CRITERIA.replace("the-practice", scenario.practice().key()));
        ada = person("ada");
        ben = person("ben");
    }

    /** How many rows each table of Reviews has for a workspace, past the row rule. */
    private static Map<String, Long> rowsOf(long workspace) {
        var all = PostgreSQLTestContainer.ownerJdbc();
        var rows = new TreeMap<String, Long>();
        for (var table : all.queryForList("""
                SELECT c.table_name FROM information_schema.columns c
                JOIN pg_tables t ON t.schemaname=c.table_schema AND t.tablename=c.table_name
                WHERE c.table_schema='reviews' AND c.column_name='workspace_id'
                """, String.class))
            rows.put(
                    table,
                    all.queryForObject(
                            "SELECT count(*) FROM reviews." + table + " WHERE workspace_id=?", Long.class, workspace));
        return rows;
    }

    private long person(String name) {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO provider_user(server_id,provider_user_key,name) SELECT server_id,?,? FROM item WHERE id=?
                RETURNING id
                """,
                Long.class,
                UUID.randomUUID().toString(),
                name,
                scenario.item().getId())));
    }

    private <T> T transaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return work.get();
        }));
    }

    private Review review(int hour) {
        return data.activeReview(scenario, account, ReviewStatus.RUNNING, start.plus(hour, ChronoUnit.HOURS), null);
    }

    private Proof quote(Place place, long writer) {
        return quote(place, writer, "v1");
    }

    private Proof quote(Place place, long writer, String revision) {
        return new Proof(
                "LOCATION",
                false,
                scenario.item().getId(),
                scenario.item().getActingConnectionId(),
                revision,
                place.partType(),
                place.partKey(),
                null,
                1,
                1,
                text.get(place),
                "On line 4: ",
                null,
                digest(place),
                null,
                null,
                null,
                List.of(writer));
    }

    private String digest(Place place) {
        return CanonicalDigest.sha256Hex(Objects.requireNonNull(text.get(place)));
    }

    /** One answer about the first comment by these people. A Finding explains an unclear one. */
    private RunAnswers answer(String option, long... people) {
        return answer(option, List.of(quote(FIRST, ada)), people);
    }

    private RunAnswers answer(String option, List<Proof> evidence, long... people) {
        return answer(FIRST, option, evidence, people);
    }

    private RunAnswers answer(Place place, String option, List<Proof> evidence, long... people) {
        var criterion = workflow.criterion("comment-clarity");
        boolean unclear = option.equals("unclear");
        var answer = new Answer(
                UUID.randomUUID(),
                criterion.id(),
                criterion.versionId(),
                "RUBRIC",
                place,
                null,
                "ANSWERED",
                null,
                option,
                null,
                null,
                null,
                answered,
                LongStream.of(people).boxed().toList(),
                List.of(new Output(
                        "MODEL", "judge", null, "call", "ANSWERED", option, null, null, 0.9, 0.8, List.of(0.2, 0.8))),
                evidence,
                unclear ? List.of(1) : List.of());
        var claim = new Claim(
                1,
                null,
                "NEGATIVE",
                "ACTIVE",
                "The comment does not say what to change.",
                "MINOR",
                "The reader has to guess.",
                List.of(scenario.practice().key()),
                List.of(scenario.practice().key()),
                List.of(quote(place, ada).asSubject()));
        var digests = new HashMap<Spot, String>();
        for (var read : text.keySet())
            digests.put(
                    new Spot(scenario.item().getId(), Objects.requireNonNull(read.partType()), read.partKey()),
                    digest(read));
        return new RunAnswers(
                List.of(new Coverage(criterion.id(), criterion.versionId(), true, List.of(place), List.of())),
                List.of(answer),
                unclear ? List.of(claim) : List.of(),
                digests);
    }

    private boolean admit(Review review, RunAnswers answers) {
        return transaction(() -> admitted(review, answers));
    }

    private boolean admitted(Review review, RunAnswers answers) {
        return admitted(review, answers, Instant.now());
    }

    private boolean admitted(Review review, RunAnswers answers, Instant at) {
        return admission.admit(run(review, Objects.requireNonNull(review.getItemVersion()), at), answers, at);
    }

    /** A run of the review about this version of the item, which is locked from here on. */
    private CriterionChecks.By run(Review review, String version, Instant at) {
        var run = data.run(workspace, review.getId(), at, at, null);
        items.lock(workspace, scenario.item().getId());
        return new CriterionChecks.By(
                workspace,
                review.getId(),
                run,
                "review-comments",
                workflow.version(),
                scenario.item().getId(),
                version,
                review.getOrderedAt(),
                versions.corrections(workspace, scenario.item().getId(), "review-comments").stream()
                        .map(one -> UUID.fromString(one.told().required("id").asString()))
                        .collect(Collectors.toSet()));
    }

    /** Stores the answers of a run about this version of the item, and gives what became of each Finding. */
    private List<FindingNews> news(Review review, String version, RunAnswers answers) {
        return news(review, version, answers, List.of());
    }

    private List<FindingNews> news(Review review, String version, RunAnswers answers, List<About> unnamed) {
        return transaction(() -> {
            var at = Instant.now();
            var by = run(review, version, at);
            admission.admit(by, answers, at);
            return findingNews.of(by, unnamed, at);
        });
    }

    private record Row(
            UUID id,
            UUID review,
            String option,
            @Nullable String end,
            @Nullable UUID replaces) {}

    private List<Row> stored() {
        return transaction(() -> jdbc.query(
                """
                SELECT id,review_id,option_key,end_reason,replaces_id FROM reviews.review_check WHERE item_id=?
                ORDER BY recorded_at,ended_at NULLS LAST
                """,
                (row, _) -> new Row(
                        row.getObject(1, UUID.class),
                        row.getObject(2, UUID.class),
                        row.getString(3),
                        row.getString(4),
                        row.getObject(5, UUID.class)),
                scenario.item().getId()));
    }

    private Row inForce() {
        return stored().stream().filter(one -> one.end() == null).findFirst().orElseThrow();
    }

    private List<Long> people(UUID check) {
        return transaction(() -> jdbc.queryForList(
                "SELECT provider_user_id FROM reviews.check_person WHERE check_id=? ORDER BY 1", Long.class, check));
    }

    private UUID explaining(UUID check) {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject(
                "SELECT finding_version_id FROM reviews.check_finding WHERE check_id=?", UUID.class, check)));
    }

    private List<String> findingStates() {
        return transaction(
                () -> jdbc.queryForList("""
                SELECT v.number||' '||v.state FROM reviews.finding_version v JOIN reviews.finding f ON f.id=v.finding_id
                WHERE f.item_id=? ORDER BY v.recorded_at,v.number
                """, String.class, scenario.item().getId()));
    }

    private UUID disputeFinding(UUID version) {
        var id = UUID.randomUUID();
        transaction(() -> {
            disputes.dispute(
                    workspace,
                    new ReviewDisputes.Dispute(id, null, version, "CLAIM", "It names the line.", account, List.of()),
                    Instant.now());
            return id;
        });
        return id;
    }

    private UUID dispute(UUID check, String about) {
        var id = UUID.randomUUID();
        transaction(() -> {
            disputes.dispute(
                    workspace,
                    new ReviewDisputes.Dispute(
                            id, check, null, about, "It names the line.", account, List.of(quote(SECOND, ben))),
                    Instant.now());
            return id;
        });
        return id;
    }

    private void correct(UUID dispute, Correction correction, UUID... withdrawn) {
        transaction(() -> {
            items.lock(workspace, scenario.item().getId());
            disputes.decide(
                    workspace,
                    new ReviewDisputes.Ruling(
                            dispute,
                            "CORRECTED",
                            "The line is the thing to change.",
                            account,
                            correction,
                            null,
                            List.of(withdrawn)),
                    Instant.now());
            return true;
        });
    }

    /** Decides about a Finding as an admin who saw this version of it, or none that is newer than the disputed one. */
    private List<FindingNews> decideFinding(UUID dispute, @Nullable UUID seen, @Nullable String statement) {
        return transaction(() -> {
            var at = Instant.now();
            items.lock(workspace, scenario.item().getId());
            disputes.decide(
                    workspace,
                    new ReviewDisputes.Ruling(
                            dispute,
                            statement == null ? "WITHDRAWN" : "CORRECTED",
                            "The line is the thing to change.",
                            account,
                            statement == null ? null : new Correction.Stated(statement),
                            seen,
                            List.of()),
                    at);
            return findingNews.decided(workspace, scenario.item().getId(), at);
        });
    }

    /** The same answers, whose Finding says what is good. */
    private static RunAnswers praising(RunAnswers said, @Nullable UUID known) {
        var claim = said.claims().getFirst();
        return new RunAnswers(
                said.coverage(),
                said.answers(),
                List.of(new Claim(
                        claim.number(),
                        known,
                        "POSITIVE",
                        claim.state(),
                        claim.statement(),
                        null,
                        claim.explanation(),
                        claim.basis(),
                        claim.learning(),
                        claim.evidence())),
                said.digests());
    }

    /** The same answers, whose Finding states the earlier one again. */
    private static RunAnswers naming(RunAnswers said, UUID known) {
        return naming(said, known, said.claims().getFirst().statement());
    }

    private static RunAnswers naming(RunAnswers said, UUID known, String statement) {
        var claim = said.claims().getFirst();
        return new RunAnswers(
                said.coverage(),
                said.answers(),
                List.of(new Claim(
                        claim.number(),
                        known,
                        claim.kind(),
                        claim.state(),
                        statement,
                        claim.severity(),
                        claim.explanation(),
                        claim.basis(),
                        claim.learning(),
                        claim.evidence())),
                said.digests());
    }

    private static final String COPY = "It copies `retryForever(job);`, and `Fix this.` names no line.";
    private static final String COPY_WITHOUT_THE_CLOSED_WORDS =
            "It copies %s, and `Fix this.` names no line.".formatted(QuotesInText.HIDDEN);

    /** Work in a repository of its own, whose words the next Finding repeats. */
    private @Nullable Scenario copied;

    /** An unclear answer that also read the copied work. Its Finding repeats the words of both, and can be a known one. */
    private RunAnswers copying(Place place, @Nullable UUID known, long... people) {
        var source = Objects.requireNonNull(copied).item();
        var read = new Proof(
                "LOCATION",
                false,
                source.getId(),
                source.getActingConnectionId(),
                "v1",
                "changed_file",
                "src/Retry.java",
                "NEW",
                1,
                1,
                "retryForever(job);",
                null,
                null,
                null,
                null,
                null,
                null,
                List.of());
        var said = answer(place, "unclear", List.of(quote(FIRST, ada), read), people);
        var claim = said.claims().getFirst();
        return new RunAnswers(
                said.coverage(),
                said.answers(),
                List.of(new Claim(
                        claim.number(),
                        known,
                        claim.kind(),
                        claim.state(),
                        COPY,
                        claim.severity(),
                        COPY,
                        claim.basis(),
                        claim.learning(),
                        claim.evidence())),
                said.digests());
    }

    /** The reader keeps the reviewed work and loses the work that the Finding also quotes. */
    private void closeTheCopied() {
        var source = Objects.requireNonNull(copied).item();
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,
                    public_observation_at=NULL
                WHERE workspace_id=? AND (server_id,native_id)=(SELECT r.server_id,r.native_id
                  FROM github.pull_request p JOIN github.repository r ON r.id=p.repository_id
                  WHERE p.server_id=? AND p.native_id::text=?)
                """, workspace, source.getServerId(), source.getNativeId()))
                .isOne();
    }

    @Test
    void shouldLeaveAQuoteOfClosedWorkOutOfAStatementAndOutOfWhatItSaysToday(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        copied = monitored.elsewhere(scenario);
        openToMembers();
        var first = transaction(() -> review(1));
        admit(first, answer("unclear", ada));
        var second = transaction(() -> review(2));
        admit(second, copying(SECOND, told().getFirst(), ada));
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        Function<Review, WorkFindingDTO> finding =
                review -> read(http, member, review.getId() + "/answers", ReviewAnswersDTO.class)
                        .findings()
                        .getFirst();

        assertThat(finding.apply(second)).satisfies(open -> {
            assertThat(open.statement()).isEqualTo(COPY);
            assertThat(open.quoteHidden()).isFalse();
        });
        closeTheCopied();
        assertThat(finding.apply(second)).satisfies(closed -> {
            assertThat(closed.statement()).isEqualTo(COPY_WITHOUT_THE_CLOSED_WORDS);
            assertThat(closed.explanation()).isEqualTo(COPY_WITHOUT_THE_CLOSED_WORDS);
            assertThat(closed.quoteHidden()).isTrue();
        });
        // Each version has its own sources, so only the later one has a gap.
        assertThat(finding.apply(first)).satisfies(earlier -> {
            assertThat(earlier.statement()).isEqualTo("The comment does not say what to change.");
            assertThat(earlier.quoteHidden()).isFalse();
            assertThat(Objects.requireNonNull(earlier.now()).statement()).isEqualTo(COPY_WITHOUT_THE_CLOSED_WORDS);
            assertThat(earlier.now().quoteHidden()).isTrue();
        });

        // A withdrawn Finding has no evidence of its own, and it keeps the words.
        var version = finding.apply(second).versionId();
        decideFinding(disputeFinding(version), version, null);
        assertThat(finding.apply(second)).satisfies(withdrawn -> {
            assertThat(withdrawn.state()).isEqualTo(FindingState.WITHDRAWN);
            assertThat(withdrawn.statement()).isEqualTo(COPY_WITHOUT_THE_CLOSED_WORDS);
            assertThat(withdrawn.quoteHidden()).isTrue();
        });
    }

    @Test
    void shouldLeaveAQuoteOfClosedWorkOutOfTheComparisonAndOfTheOpenFindings(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        copied = monitored.elsewhere(scenario);
        openToMembers();
        var first = transaction(() -> review(1));
        admit(first, copying(FIRST, null, ada));
        transaction(() -> jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                first.getId()));
        var second = transaction(() -> review(2));
        admit(second, answer("clear", ben));
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        Supplier<String> compared = () -> read(http, member, second.getId() + "/comparison", ReviewComparisonDTO.class)
                .workflows()
                .getFirst()
                .findings()
                .getFirst()
                .statement();
        Supplier<String> listed = () ->
                findings(http, member, "?work=EVERYONE").content().getFirst().statement();

        assertThat(compared.get()).isEqualTo(COPY);
        assertThat(listed.get()).isEqualTo(COPY);
        closeTheCopied();
        assertThat(compared.get()).isEqualTo(COPY_WITHOUT_THE_CLOSED_WORDS);
        assertThat(listed.get()).isEqualTo(COPY_WITHOUT_THE_CLOSED_WORDS);
    }

    /** The sentence would be stored with the gap. */
    @ParameterizedTest
    @ValueSource(strings = {"CORRECTED", "STANDS", "WITHDRAWN"})
    void shouldLetAnAdminCorrectAStatementOnlyWithAllItsWords(
            String later, @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        copied = monitored.elsewhere(scenario);
        openToMembers();
        admit(transaction(() -> review(1)), copying(FIRST, null, ada));
        var version = explaining(inForce().id());
        String path = reviews() + "disputes/" + disputeFinding(version);
        String admin = ReviewIntegrationData.memberToken(scenario);
        String corrected = """
                {"decision":"CORRECTED","reason":"It names the line.","statement":"%s"}""";

        send(http, HttpMethod.PATCH, admin, path, corrected.formatted(COPY_WITHOUT_THE_CLOSED_WORDS))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        closeTheCopied();
        send(http, HttpMethod.PATCH, admin, path, corrected.formatted("It copies other work."))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("You can’t correct this Finding, because it quotes work that you can’t open. You can"
                        + " withdraw it or let it stand.");
        assertThat(findingStates()).containsExactly("1 ACTIVE");
        assertThat(transaction(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM reviews.dispute WHERE workspace_id=? AND decision IS NULL",
                        Integer.class,
                        workspace)))
                .isOne();

        if (later.equals("CORRECTED")) openToMembers();
        String decision =
                later.equals("CORRECTED") ? corrected.formatted("It copies other work.") : """
                        {"decision":"%s","reason":"The example still applies."}""".formatted(later);
        send(http, HttpMethod.PATCH, admin, path, decision)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private static Correction says(String option) {
        return new Correction.Answered("ANSWERED", null, option, null, null);
    }

    @Test
    void shouldKeepWhatEachReviewAnsweredAndContinueItsFinding() {
        admit(review(1), answer("unclear", ada));
        var first = inForce();
        assertThat(people(first.id())).containsExactly(ada);
        admit(review(2), naming(answer("unclear", ada), told().getFirst()));
        assertThat(inForce().replaces()).isEqualTo(first.id());
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 ACTIVE");
        admit(review(3), answer("clear", ada));
        // Another answer says nothing about the Finding. Only a run that looked at it again, or a person, ends it.
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 ACTIVE");
        assertThat(stored()).extracting(Row::end).containsExactly("REPLACED", "REPLACED", null);
        assertThat(transaction(() -> jdbc.queryForMap("""
                SELECT evaluator_name AS name,cardinality(probabilities) AS probabilities FROM reviews.evaluator_output
                WHERE check_id=?
                """, first.id())))
                .containsEntry("name", "judge")
                .containsEntry("probabilities", 2);
    }

    /** The requirement that the newest answer rests on can be erased without the work itself. */
    @Test
    void shouldNotBringAnEarlierAnswerBackWhenTheOneThatReplacedItIsErased() {
        admit(review(1), answer("unclear", ada));
        admit(review(2), answer("clear", ada));
        var newest = inForce();
        transaction(() -> jdbc.update("DELETE FROM reviews.review_check WHERE id=?", newest.id()));
        assertThat(stored()).extracting(Row::option, Row::end).containsExactly(tuple("unclear", "REPLACED"));
    }

    @Test
    void shouldTellWhatBecameOfAFinding() {
        data.linkToGitHub(scenario);
        long me = me();
        var first = news(review(1), "v1", answer("unclear", me)).getFirst();
        assertThat(first.news()).isEqualTo(News.FIRST);
        assertThat(first.severity()).isEqualTo("MINOR");
        // The author of the comment is responsible, whoever wrote the item.
        assertThat(first.about()).containsExactly(new About(account, false));
        var id = first.findingId();
        assertThat(news(review(2), "v1", naming(answer("unclear", me), id)))
                .extracting(FindingNews::findingId, FindingNews::news)
                .containsExactly(tuple(id, News.AGAIN));
        assertThat(news(review(3), "v1", naming(answer("unclear", me), id, "It names no line.")))
                .extracting(FindingNews::findingId, FindingNews::news)
                .containsExactly(tuple(id, News.CHANGED));

        // Another answer about the same words was the right one all the time.
        var wrong = news(review(4), "v1", answer("clear", me));
        assertThat(wrong)
                .extracting(FindingNews::findingId, FindingNews::news, FindingNews::severity, FindingNews::about)
                .containsExactly(tuple(id, News.WITHDRAWN, null, List.of()));
        assertThat(news(review(5), "v1", answer("clear", me))).isEmpty();
        news(review(6), "v1", naming(answer("unclear", me), id));
        assertThat(news(review(7), "v2", answer("clear", me)))
                .extracting(FindingNews::findingId, FindingNews::news)
                .containsExactly(tuple(id, News.REPAIRED));
        news(review(8), "v2", naming(answer("unclear", me), id));
        // The comment is gone.
        text.remove(FIRST);
        assertThat(news(review(9), "v3", answer(SECOND, "clear", List.of(quote(SECOND, ada)), me)))
                .extracting(FindingNews::findingId, FindingNews::news)
                .containsExactly(tuple(id, News.LAPSED));
    }

    /** A strength is not repaired: the work changed, and nobody says it any more. */
    @Test
    void shouldTellWhatBecameOfAStrength() {
        data.linkToGitHub(scenario);
        long me = me();
        var first = news(review(1), "v1", praising(answer("unclear", me), null)).getFirst();
        assertThat(first)
                .extracting(FindingNews::news, FindingNews::positive, FindingNews::severity, FindingNews::about)
                .containsExactly(News.FIRST, true, null, List.of(new About(account, false)));
        assertThat(news(review(2), "v1", praising(answer("unclear", me), first.findingId())))
                .extracting(FindingNews::findingId, FindingNews::news, FindingNews::positive)
                .containsExactly(tuple(first.findingId(), News.AGAIN, true));
        assertThat(news(review(3), "v2", answer("clear", me)))
                .extracting(FindingNews::findingId, FindingNews::news, FindingNews::positive)
                .containsExactly(tuple(first.findingId(), News.LAPSED, true));
    }

    /** The answer stays about nobody, and the Finding still reaches somebody. */
    @Test
    void shouldTellWhoIsNamedForItWhenTheQuestionHoldsNobodyResponsible() {
        data.linkToGitHub(scenario);
        long me = me();
        var unnamed = List.of(new About(account, true));
        // The question names the author of the comment, whom the run may know nothing about.
        assertThat(news(review(1), "v1", answer("unclear"), unnamed))
                .extracting(FindingNews::about)
                .containsExactly(List.of());
        assertThat(news(review(2), "v1", answer("unclear", me), unnamed).stream()
                        .filter(one -> one.news() == News.FIRST))
                .extracting(FindingNews::about)
                .containsExactly(List.of(new About(account, false)));

        workflow = published.publish(
                workspace,
                "review-comments",
                2,
                CRITERIA.replace("the-practice", scenario.practice().key())
                        .replace("\"responsible\":{\"scope\":\"SUBJECT\",\"role\":\"author\"},", ""));
        assertThat(news(review(3), "v1", answer("unclear"), unnamed).stream().filter(one -> one.news() == News.FIRST))
                .extracting(FindingNews::about)
                .containsExactly(unnamed);
        assertThat(people(stored().getLast().id())).isEmpty();
    }

    @Test
    void shouldTellWhatAnAdminDecidedAboutAFindingAndThatItReturned() {
        data.linkToGitHub(scenario);
        long me = me();
        var id = news(review(1), "v1", answer("unclear", me)).getFirst().findingId();
        var first = explaining(inForce().id());
        var corrected = decideFinding(disputeFinding(first), first, "It names no line.");
        assertThat(corrected)
                .extracting(FindingNews::findingId, FindingNews::news, FindingNews::severity, FindingNews::about)
                .containsExactly(tuple(id, News.CHANGED, "MINOR", List.of(new About(account, false))));
        var newest = corrected.getFirst().versionId();
        assertThat(decideFinding(disputeFinding(newest), newest, null))
                .extracting(FindingNews::findingId, FindingNews::news)
                .containsExactly(tuple(id, News.WITHDRAWN));
        assertThat(news(review(2), "v1", naming(answer("unclear", me), id))).isEmpty();
        text.put(FIRST, "Fix this please.");
        assertThat(news(review(3), "v2", naming(answer("unclear", me), id)))
                .extracting(FindingNews::findingId, FindingNews::news)
                .containsExactly(tuple(id, News.RETURNED));
    }

    @Test
    void shouldGiveTheWordsOfAFindingUntilAPersonInItIsErased() {
        var version = news(review(1), "v1", answer("unclear", ben)).getFirst().versionId();
        Supplier<Map<UUID, Words>> words =
                () -> transaction(() -> findingNews.of(workspace, List.of(version, UUID.randomUUID())));
        assertThat(words.get()).containsOnlyKeys(version).hasEntrySatisfying(version, said -> {
            assertThat(said.statement()).isEqualTo("The comment does not say what to change.");
            assertThat(said.explanation()).isEqualTo("The reader has to guess.");
            assertThat(said.places()).containsExactly(new FindingWords.Place("comment", "1", 1, 1, false));
        });
        var erased = identity(ada);
        jdbc.update("""
                INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)
                VALUES (gen_random_uuid(),?,?,'','ERASED')
                """, erased.serverId(), erased.subject());
        assertThat(words.get()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopWhatWaitsOfAWorkflowThatAnAdminTurnedOffAfterTheReviewWasAskedFor(boolean onAgain) {
        var version = news(review(1), "v1", answer("unclear", ben)).getFirst().versionId();
        transaction(() -> jdbc.update("""
                UPDATE review_assignment SET workflow_version='{"workflow":"review-comments"}' WHERE workspace_id=?
                """, workspace));
        Supplier<Set<UUID>> stopped =
                () -> transaction(() -> findingNews.among(workspace, List.of(version, UUID.randomUUID())));
        assertThat(stopped.get()).isEmpty();

        // An admin who turned it off before the review was asked for, and on again, wants this one.
        turnOff(start.minusSeconds(1));
        turnOn();
        transaction(() ->
                jdbc.update("UPDATE review SET created_at=? WHERE workspace_id=?", Timestamp.from(start), workspace));
        assertThat(stopped.get()).isEmpty();

        turnOff(start.plusSeconds(1));
        if (onAgain) turnOn();
        assertThat(stopped.get()).containsExactly(version);
    }

    private void turnOff(Instant at) {
        transaction(() -> jdbc.update("""
                UPDATE workflow_head SET off_version_id=active_version_id,active_version_id=NULL,turned_off_at=?
                WHERE workspace_id=? AND workflow_key='review-comments'
                """, Timestamp.from(at), workspace));
    }

    private void turnOn() {
        transaction(() -> jdbc.update("""
                UPDATE workflow_head SET active_version_id=off_version_id,off_version_id=NULL
                WHERE workspace_id=? AND workflow_key='review-comments'
                """, workspace));
    }

    @Test
    void shouldStoreNothingOfARunThatNamesAnUnknownFinding() {
        var unknown = naming(answer("unclear", ada), UUID.randomUUID());
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> admit(review(1), unknown));
        assertThat(stored()).isEmpty();
    }

    @Test
    void shouldReplaceNothingWithAnOlderReviewThatEndsLast() {
        var older = review(1);
        admit(review(2), answer("clear", ada));
        var current = inForce();
        admit(older, answer("unclear", ada));
        assertThat(inForce()).isEqualTo(current);
        assertThat(stored())
                .hasSize(2)
                .filteredOn(one -> one.review().equals(older.getId()))
                .singleElement()
                .satisfies(one -> assertThat(one.end()).isEqualTo("REPLACED"));
        assertThat(findingStates()).isEmpty();
    }

    @Test
    void shouldLeaveTheAnswerOfTheLaterReviewInForceWhenTwoReviewsEndAtOnce() {
        for (boolean olderFirst : List.of(true, false)) {
            publishAgain();
            var older = review(1);
            var later = review(2);
            var one = new Object() {
                Tx<Boolean> of(Review review, String option) {
                    return Tx.stopping(() -> admit(review, answer(option, ada)), "review_coverage");
                }
            };
            var outcome = olderFirst
                    ? meetings.meet(one.of(older, "unclear"), Tx.running(() -> admit(later, answer("clear", ada))))
                    : meetings.meet(one.of(later, "clear"), Tx.running(() -> admit(older, answer("unclear", ada))));
            assertThat(outcome.secondWaited()).isTrue();
            assertThat(inForce().review()).isEqualTo(later.getId());
            assertThat(stored()).hasSize(2);
        }
    }

    private void publishAgain() {
        publish();
    }

    @Test
    void shouldLetTheAnswerOfAPersonStandUntilTheWorkChanges() {
        admit(review(1), answer("unclear", ada));
        var explains = explaining(inForce().id());
        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> correct(dispute(inForce().id(), "ANSWER"), says("clear"), UUID.randomUUID()));
        correct(dispute(inForce().id(), "ANSWER"), says("clear"), explains);
        var corrected = inForce();
        assertThat(corrected.option()).isEqualTo("clear");
        assertThat(people(corrected.id())).containsExactly(ada);
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 WITHDRAWN");

        var told = transaction(
                () -> versions.corrections(workspace, scenario.item().getId(), "review-comments"));
        assertThat(told).singleElement().satisfies(one -> {
            assertThat(one.told().path("answer").asString()).isEqualTo("Clear");
            assertThat(one.told().path("reason").asString()).isEqualTo("The line is the thing to change.");
            // The evidence of the replaced answer, and the place that the person pointed at.
            assertThat(one.told().path("evidence")).hasSize(2);
            assertThat(one.people()).hasSize(2);
        });

        var same = review(2);
        admit(same, answer("unclear", ada));
        assertThat(inForce()).isEqualTo(corrected);
        assertThat(transaction(() -> jdbc.queryForObject(
                        "SELECT corrected_check_id FROM reviews.review_not_checked WHERE review_id=? AND reason='CORRECTION_STANDS'",
                        UUID.class,
                        same.getId())))
                .isEqualTo(corrected.id());
        // The Finding only explained the answer that did not come into force.
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 WITHDRAWN");
        // The evidence that the person pointed at now says something else.
        text.put(SECOND, "Never mind.");
        admit(review(3), answer("unclear", ada));
        assertThat(inForce().replaces()).isEqualTo(corrected.id());
    }

    @Test
    void shouldKeepAPersonAwayFromEveryLaterAnswerAfterACorrection() {
        published.practice(workspace, scenario.practice().key(), "Newer words that no run has read.");
        admit(review(1), answer("unclear", ada, ben));
        correct(dispute(inForce().id(), "PERSON"), new Correction.About(List.of(ada)));
        assertThat(people(inForce().id())).containsExactly(ada);
        // Nobody withdrew the Finding, and the answer of the run stays.
        assertThat(findingStates()).containsExactly("1 ACTIVE");
        assertThat(transaction(() -> jdbc.queryForMap("""
                SELECT (SELECT p.summary FROM reviews.finding_basis b JOIN learning_entry_version p
                      ON p.id=b.learning_entry_version_id WHERE b.finding_version_id=v.id) AS basis,
                  (SELECT p.summary FROM reviews.finding_learning l JOIN learning_entry_version p
                      ON p.id=l.learning_entry_version_id WHERE l.finding_version_id=v.id) AS learning,
                  (SELECT e.part_key FROM reviews.evidence e WHERE e.finding_version_id=v.id AND e.is_subject) AS about
                FROM reviews.finding_version v WHERE v.id=?
                """, explaining(inForce().id()))))
                .containsEntry("basis", "Say what to change.")
                .containsEntry("learning", "Say what to change.")
                .containsEntry("about", "1");
        for (int hour = 2; hour < 4; hour++) {
            admit(review(hour), answer(hour == 2 ? "clear" : "unclear", ada, ben));
            assertThat(inForce().option()).isEqualTo(hour == 2 ? "clear" : "unclear");
            assertThat(people(inForce().id())).containsExactly(ada);
        }
    }

    /** The team works by its practices. A competency says what one can do, which gives nobody a right to ask for it. */
    @Test
    void shouldRestAFindingOnPracticesOnly() {
        published.competency(workspace, "a-skill");
        var practice = scenario.practice().key();
        var said = answer("unclear", ada);
        var claim = said.claims().getFirst();
        admit(
                review(1),
                new RunAnswers(
                        said.coverage(),
                        said.answers(),
                        List.of(new Claim(
                                claim.number(),
                                null,
                                claim.kind(),
                                claim.state(),
                                claim.statement(),
                                claim.severity(),
                                claim.explanation(),
                                List.of("a-skill", practice),
                                List.of("a-skill"),
                                claim.evidence())),
                        said.digests()));
        assertThat(transaction(() -> jdbc.queryForList("""
                SELECT 'basis ' || e.key FROM reviews.finding_basis b JOIN learning_entry e ON e.id=b.learning_entry_id
                WHERE b.workspace_id=?
                UNION ALL
                SELECT 'learning ' || e.key FROM reviews.finding_learning l
                JOIN learning_entry e ON e.id=l.learning_entry_id WHERE l.workspace_id=?
                """, String.class, workspace, workspace)))
                .containsExactlyInAnyOrder("basis " + practice, "learning a-skill");
    }

    @Test
    void shouldDecideADisputeOnceAndOnlyAboutTheSameAnswer() {
        admit(review(1), answer("unclear", ada));
        var first = dispute(inForce().id(), "ANSWER");
        var second = dispute(inForce().id(), "ANSWER");
        // A later review gave the same answer, so the objection is still about what stands now.
        admit(review(2), answer("unclear", ada));
        correct(first, says("clear"));
        assertThat(inForce().option()).isEqualTo("clear");
        assertThatIllegalStateException().isThrownBy(() -> correct(first, says("clear")));
        assertThatIllegalStateException().isThrownBy(() -> correct(second, says("clear")));
        assertThat(stored()).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "It asks for a shorter name."})
    void shouldRefuseADecisionAboutAFindingThatChangedSinceTheAdminSawIt(String corrected) {
        var statement = corrected.isEmpty() ? null : corrected;
        admit(review(1), answer("unclear", ada));
        var disputed = explaining(inForce().id());
        var dispute = disputeFinding(disputed);
        admit(review(2), naming(answer("unclear", ada), told().getFirst(), "It names no line."));
        var newest = explaining(inForce().id());

        assertThatIllegalStateException().isThrownBy(() -> decideFinding(dispute, null, statement));
        assertThatIllegalStateException().isThrownBy(() -> decideFinding(dispute, disputed, statement));
        var other = finding();
        var unrelated = transaction(() -> Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM reviews.finding_version WHERE finding_id=?", UUID.class, other)));
        assertThatIllegalArgumentException().isThrownBy(() -> decideFinding(dispute, unrelated, statement));

        // No refusal used up the dispute.
        decideFinding(dispute, newest, statement);
        assertThat(transaction(() -> jdbc.queryForList("""
                        SELECT v.number||' '||v.state||' '||v.statement FROM reviews.finding_version v
                        WHERE v.finding_id=(SELECT n.finding_id FROM reviews.finding_version n WHERE n.id=?)
                        ORDER BY v.number DESC LIMIT 1
                        """, String.class, newest)))
                .containsExactly(statement == null ? "3 WITHDRAWN It names no line." : "3 ACTIVE " + statement);
    }

    @Test
    void shouldFollowADuplicateOnlyWhileTheOtherFindingIsActive() {
        admit(review(1), answer("clear", ada));
        var kept = finding();
        var twin = finding();
        var third = finding();
        duplicate(twin, kept);
        assertThat(told()).containsExactlyInAnyOrder(kept, third);
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> duplicate(third, twin));
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> duplicate(kept, third));
        transaction(() -> jdbc.update("""
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,statement)
                VALUES (gen_random_uuid(),?,?,'POSITIVE',2,'v1','WITHDRAWN','Good.')
                """, workspace, kept));
        // The run also gets the withdrawn one, so that it does not say it again.
        assertThat(told()).containsExactlyInAnyOrder(kept, twin, third);
    }

    @Test
    void shouldEraseWhatWasFoundInAnItemAndOnlyTheWordsThatOtherWorkQuotes() {
        admit(review(1), answer("unclear", ada));
        dispute(inForce().id(), "ANSWER");
        var erased = scenario;
        var other = data.onOtherWork(scenario);
        scenario = other;
        admit(review(1), answer("unclear", ada));
        var quoting = inForce().id();
        long gone = erased.item().getId();
        transaction(() -> jdbc.update(
                "UPDATE reviews.evidence SET item_id=? WHERE workspace_id=? AND item_id=?",
                gone,
                workspace,
                other.item().getId()));

        long elsewhere = data.scenario().workspace().getId();
        transactions.executeWithoutResult(_ -> checks.erase(elsewhere, List.of(gone)));
        scenario = erased;
        assertThat(stored()).hasSize(1);

        transaction(() -> checks.erase(workspace, List.of(gone)));
        assertThat(stored()).isEmpty();
        assertThat(findingStates()).isEmpty();
        scenario = other;
        assertThat(inForce().id()).isEqualTo(quoting);
        assertThat(findingStates()).containsExactly("1 ACTIVE");
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT coalesce(quote,quote_before) FROM reviews.evidence WHERE workspace_id=?",
                        String.class,
                        workspace)))
                .isNotEmpty()
                .containsOnlyNulls();
    }

    /** As when a person takes their messages back. Work of another kind keeps what it says about them. */
    @Test
    void shouldEraseWhatIsAboutOnePersonAndKeepWhatIsAlsoAboutSomebodyElse() {
        var kind = scenario.item().getKind().value();
        var person = List.of(identity(ada));
        admit(review(0), answer("unclear", ada));
        var alone = inForce().id();
        // It ends the answer about Ada alone. What ended goes too.
        admit(review(1), answer(SECOND, "unclear", List.of(quote(SECOND, ben)), ada, ben));
        var shared = inForce().id();
        // The Finding about both says something else for Ada alone.
        var aboutAda = UUID.randomUUID();
        transaction(() -> jdbc.update("""
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,statement,
                    severity)
                SELECT ?,workspace_id,finding_id,kind,2,item_version,'WITHDRAWN','Only about Ada.',severity
                FROM reviews.finding_version WHERE id=?
                """, aboutAda, explaining(shared))
                + jdbc.update(
                        "INSERT INTO reviews.check_finding(workspace_id,check_id,finding_version_id) VALUES (?,?,?)",
                        workspace,
                        alone,
                        aboutAda));
        long elsewhere = data.scenario().workspace().getId();
        assertThat(transaction(() -> checks.eraseAbout(workspace, "slack.thread", null, person)))
                .isEmpty();
        transactions.executeWithoutResult(_ ->
                assertThat(checks.eraseAbout(elsewhere, kind, null, person)).isEmpty());
        assertThat(stored()).hasSize(2);
        assertThat(transaction(() -> checks.itemsAbout(workspace, kind, null, person)))
                .containsExactly(scenario.item().getId());

        var erased = transaction(() -> checks.eraseAbout(workspace, kind, null, person))
                .orElseThrow();

        assertThat(erased.items()).containsExactly(scenario.item().getId());
        assertThat(erased.findings()).hasSize(2);
        assertThat(stored()).extracting(Row::id).containsExactly(shared);
        assertThat(people(shared)).containsExactly(ben);
        assertThat(findingStates()).containsExactly("1 ACTIVE");
        assertThat(quotes()).containsExactly("Return early.");
        assertThat(transaction(() -> checks.eraseAbout(workspace, kind, null, person)))
                .as("a second erasure finds nothing")
                .isEmpty();
    }

    @Test
    void shouldKeepTheAnswerWithoutThePersonAndTheirWordsAfterAnErasure(
            @Autowired ReviewPeoplePersonDataCatalog catalog) {
        admit(review(0), answer("unclear", ada, ben));
        var check = inForce().id();
        var dispute = dispute(check, "ANSWER");
        correct(dispute, says("clear"));
        // Ada has no account, so only the identity finds the rows.
        var author = new PersonScope(null, List.of(identity(ada)), List.of());

        assertThat(erase(catalog, "check_person", author))
                .anySatisfy(row -> assertThat(row.path("answer").asString()).isEqualTo("Unclear"));
        assertThat(erase(catalog, "evidence_person", author))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.path("quote").asString()).isEqualTo("Fix this."));

        assertThat(people(check)).containsExactly(ben);
        assertThat(stored()).extracting(Row::option).containsExactly("unclear", "clear");
        assertThat(quotes()).containsExactly("Return early.");

        var admin = new PersonScope(account, List.of(), List.of());
        assertThat(erase(catalog, "dispute_created_actor", admin)).hasSize(1);
        assertThat(erase(catalog, "dispute_decided_actor", admin)).hasSize(1);
        assertThat(erase(catalog, "evaluator_output_actor", admin)).hasSize(1);
        assertThat(transaction(() -> jdbc.queryForList("""
                SELECT num_nonnulls(created_by_id,decided_by_id)||' '||decision||' '||coalesce(reason,'-')||' '||decision_reason
                FROM reviews.dispute WHERE id=?
                """, String.class, dispute)))
                .containsExactly("0 CORRECTED - [erased]");
    }

    /** A comment about this Finding can show the words of a colleague whom it does not tell. */
    @Test
    void shouldNameEverybodyWhoseWordsATextAboutAFindingCanShow(@Autowired FindingWriters writers) {
        long cem = person("cem");
        admit(review(0), answer("unclear", List.of(quote(FIRST, ben)), cem));
        transaction(() -> jdbc.update("""
                INSERT INTO reviews.evidence_person(workspace_id,evidence_id,account_id)
                SELECT workspace_id,id,? FROM reviews.evidence WHERE workspace_id=? AND check_id IS NOT NULL
                """, account, workspace));

        // Ada wrote the quote of the Finding and Ben the quote of the answer. The answer is about Cem, who wrote none.
        assertThat(transaction(() -> writers.of(workspace, findingVersions())))
                .isEqualTo(new Writers(
                        Set.of(SourceDependencies.writer(identity(ada)), SourceDependencies.writer(identity(ben))),
                        Set.of(account)));
    }

    @Test
    void shouldNameNoWriterToAnotherWorkspaceOrWithoutAFinding(@Autowired FindingWriters writers) {
        admit(review(0), answer("unclear", ada));
        long elsewhere = data.scenario().workspace().getId();

        var nobody = new Writers(Set.of(), Set.of());
        assertThat(transaction(() -> writers.of(workspace, findingVersions()))).isNotEqualTo(nobody);
        assertThat(transaction(() -> writers.of(elsewhere, findingVersions()))).isEqualTo(nobody);
        assertThat(transaction(() -> writers.of(workspace, List.of()))).isEqualTo(nobody);
    }

    private List<UUID> findingVersions() {
        return jdbc
                .queryForList("SELECT id FROM reviews.finding_version WHERE workspace_id=?", UUID.class, workspace)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** The sentence is too short for a search of its words, so only its writers find it. */
    @Test
    void shouldEraseTheSentenceThatAnAnswerIsMeasuredAgainstWithEachOfItsWriters(
            @Autowired ReviewPeoplePersonDataCatalog catalog) {
        var given = answer("unclear", List.of(quote(FIRST, ada)), ada);
        long cem = person("cem");
        admit(
                review(0),
                new RunAnswers(
                        given.coverage(),
                        List.of(measured(
                                given.answers().getFirst(), scenario.item().getId(), "Encrypt backups.", ben, cem)),
                        given.claims(),
                        given.digests()));
        correct(dispute(inForce().id(), "ANSWER"), says("clear"));
        Supplier<List<JsonNode>> told = () -> transaction(
                () -> versions.corrections(workspace, scenario.item().getId(), "review-comments").stream()
                        .map(FindingVersions.Earlier::told)
                        .toList());
        assertThat(told.get())
                .singleElement()
                .satisfies(one -> assertThat(one.path("requirement").asString()).isEqualTo("Encrypt backups."));

        assertThat(erase(catalog, "evidence_person", new PersonScope(null, List.of(identity(cem)), List.of())))
                .extracting(row -> row.path("quote").asString())
                .as("of the answer and of its correction")
                .containsExactly("Encrypt backups.", "Encrypt backups.");

        assertThat(quotes()).containsExactlyInAnyOrder("Fix this.", "Return early.");
        assertThat(told.get())
                .singleElement()
                .satisfies(one -> assertThat(one.has("requirement")).isFalse());
        assertThat(stored()).extracting(Row::option).containsExactly("unclear", "clear");
    }

    /** An erasure chooses its rows first. A correction that copies them after that would keep the words. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveNoCopyOfAQuoteWhenItsWriterIsErasedWhileAnAdminCorrectsTheAnswer(
            boolean eraserFirst,
            @Autowired MonitoredPullRequestData monitored,
            @Autowired ReviewPeoplePersonDataCatalog catalog,
            @Autowired ReviewAnswersService answers) {
        scenario = monitored.of(scenario);
        openToMembers();
        admit(review(1), answer("unclear", ada));
        var dispute = dispute(inForce().id(), "ANSWER");
        var decision = new DisputeDecisionRequestDTO(
                DisputeDecision.CORRECTED,
                "The line is the thing to change.",
                new CorrectAnswerDTO(AnswerStatus.ANSWERED, "clear", null, null),
                null,
                null,
                null,
                null);
        Supplier<Integer> correct = () -> OrganizationJobs.workspace(workspace).call(() -> {
            answers.decide(workspace, account, dispute, decision);
            return 1;
        });
        Supplier<Integer> erase = () ->
                erasing(catalog, "evidence_person", new PersonScope(null, List.of(identity(ada)), List.of()), () -> {});

        var outcome = eraserFirst
                ? meetings.meet(Tx.stopping(erase, "reviews.evidence_person"), Tx.running(correct))
                : meetings.meet(Tx.stopping(correct, "INSERT INTO reviews.evidence"), Tx.running(erase));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(stored()).extracting(Row::option).containsExactly("unclear", "clear");
        assertThat(quotes()).containsExactly("Return early.");
        assertThat(transaction(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM reviews.evidence_person WHERE workspace_id=? AND provider_user_id=?",
                        Long.class,
                        workspace,
                        ada)))
                .isZero();
    }

    /**
     * A disconnect ends the link and leaves it on the account, and the answers name only the provider account. What the
     * person answered in the web app is no Slack data, so it stays with a Finding that is also about somebody else.
     */
    @Test
    void shouldEraseTheAnswersOfAnOptOutAfterTheLinkEndedAndKeepWhatThePersonAnsweredInTheWebApp(
            @Autowired ConversationFeedbackErasure conversations, @Autowired ConversationContextLocks context) {
        scenario = data.onOtherWork(scenario, new ItemKind("slack.thread"), 1735732800L);
        admit(review(0), answer("unclear", ada));
        admit(review(1), answer(SECOND, "unclear", List.of(quote(SECOND, ben)), ada, ben));
        var shared = inForce().id();
        assertThat(transaction(() -> jdbc.update("""
                INSERT INTO identity(account_id,server_id,provider_user_key,linked_via,disabled_at)
                SELECT ?,server_id,provider_user_key,'MANUAL',now() FROM provider_user WHERE id=?
                """, account, ada))).isOne();
        var said = UUID.randomUUID();
        transaction(() -> jdbc.update("""
                INSERT INTO feedback_response(id,workspace_id,account_id,finding_version_id,resolution)
                VALUES (?,?,?,?,'ADDRESSED')
                """, said, workspace, account, explaining(shared)));

        assertThat(transaction(() -> {
                    context.exclude(List.of(workspace));
                    return conversations.eraseConversationFeedbackAboutUser(workspace, account, null);
                }))
                .isPositive();

        assertThat(stored()).extracting(Row::id).containsExactly(shared);
        assertThat(people(shared)).containsExactly(ben);
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT id FROM feedback_response WHERE workspace_id=?", UUID.class, workspace)))
                .containsExactly(said);
    }

    /** The correction copies the answer with its people, and the erasure of the opt-out would not see that copy. */
    @Test
    void shouldLeaveNoCopyOfAnAnswerAboutSomebodyWhoOptsOutWhileAnAdminCorrectsIt(
            @Autowired ConversationFeedbackErasure conversations, @Autowired ConversationContextLocks context) {
        var person = identity(ada);
        var leaves = new PersonCopyIdentity("GITHUB", person.serverId(), person.subject(), null);
        scenario = data.onOtherWork(scenario, new ItemKind("slack.thread"), 1735732800L);
        admit(review(1), answer("unclear", ada));
        var dispute = dispute(inForce().id(), "ANSWER");
        Supplier<Integer> correct = () -> {
            correct(dispute, says("clear"));
            return 1;
        };
        Supplier<Integer> optOut = () -> transaction(() -> {
            context.exclude(List.of(workspace));
            return conversations.eraseConversationFeedbackAboutUser(workspace, null, leaves);
        });

        var outcome = meetings.meet(Tx.stopping(correct, "INSERT INTO reviews.check_person"), Tx.running(optOut));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(outcome.second()).isPositive();
        assertThat(stored()).isEmpty();
        assertThat(findingStates()).isEmpty();
        assertThat(quotes()).isEmpty();
    }

    @Test
    void shouldRefuseTheDisputeOfAPersonWhoseErasureStartedFirst(
            @Autowired MonitoredPullRequestData monitored,
            @Autowired ReviewPeoplePersonDataCatalog catalog,
            @Autowired ReviewAnswersService answers) {
        scenario = monitored.of(scenario);
        openToMembers();
        admit(review(1), answer("unclear", ada));
        var check = inForce().id();
        long member = Objects.requireNonNull(data.member(workspace).getId());
        Supplier<HttpStatusCode> dispute =
                () -> OrganizationJobs.workspace(workspace).call(() -> {
                    try {
                        answers.dispute(
                                workspace, member, new DisputeRequestDTO(check, DisputeAbout.ANSWER, "Not so."));
                        return HttpStatus.CREATED;
                    } catch (ResponseStatusException refused) {
                        return refused.getStatusCode();
                    }
                });
        var outcome = meetings.meet(
                Tx.stopping(
                        () -> erasing(
                                catalog,
                                "dispute_created_actor",
                                new PersonScope(member, List.of(), List.of()),
                                () -> jdbc.update("UPDATE account SET status='DELETING' WHERE id=?", member)),
                        "UPDATE account"),
                Tx.running(dispute));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(outcome.second()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(transaction(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM reviews.dispute WHERE workspace_id=?", Long.class, workspace)))
                .isZero();
    }

    /** One pass of an erasure over one store, with the fence that the pass holds. Returns how many rows it erased. */
    private int erasing(ReviewPeoplePersonDataCatalog catalog, String name, PersonScope person, Runnable admission) {
        var store = catalog.contributors().stream()
                .filter(one -> one.store().equals(name))
                .findFirst()
                .orElseThrow();
        return Objects.requireNonNull(transactions.execute(_ -> {
            fence.holdForErasure();
            owners.ofPerson(person.accountId(), person.identities());
            admission.run();
            return Math.toIntExact(store.erase(store.select(person), person));
        }));
    }

    @Test
    @UnboundEntryPoint
    void shouldDeleteWhatReviewsSaidWhenTheHistoryOfTheWorkEnded(
            @Autowired CheckRetentionService retention, @Autowired Retention history) {
        var cutoff = history.historyCutoff(Instant.now());
        var organization = fixtureSql.first().bind();
        var kept = organization.call(() -> {
            // A dispute of last month keeps the whole item.
            ended(cutoff.minus(2, ChronoUnit.DAYS));
            var disputed = scenario;
            dispute(inForce().id(), "ANSWER");
            scenario = data.onOtherWork(scenario);
            ended(cutoff.plus(1, ChronoUnit.DAYS));
            var recent = scenario;
            scenario = data.onOtherWork(scenario);
            ended(cutoff.minus(2, ChronoUnit.DAYS));
            return List.of(disputed, recent);
        });

        ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
        retention.purge();

        organization.run(() -> {
            assertThat(stored()).isEmpty();
            assertThat(findingStates()).isEmpty();
            for (var one : kept) {
                scenario = one;
                assertThat(stored()).hasSize(1);
                assertThat(findingStates()).containsExactly("1 ACTIVE");
            }
        });
    }

    @Test
    @UnboundEntryPoint
    void shouldDeleteTheEndedHistoryOfEachWorkspaceAndNothingOfAnother(
            @Autowired CheckRetentionService retention, @Autowired Retention history) {
        var cutoff = history.historyCutoff(Instant.now());
        var organization = fixtureSql.first().bind();
        organization.run(() -> ended(cutoff.plus(1, ChronoUnit.DAYS)));
        long recent = workspace;
        var before = rowsOf(recent);
        assertThat(before).containsEntry("review_check", 1L).containsEntry("finding", 1L);
        var old = new ArrayList<Long>();
        for (int i = 0; i < 2; i++) {
            organization.run(() -> {
                enter(data.inAnotherWorkspace(scenario));
                ended(cutoff.minus(2, ChronoUnit.DAYS));
            });
            old.add(workspace);
        }

        ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
        retention.purge();

        assertThat(old)
                .allSatisfy(one -> assertThat(rowsOf(one))
                        .containsEntry("review_check", 0L)
                        .containsEntry("finding", 0L)
                        .containsEntry("evidence", 0L));
        assertThat(rowsOf(recent)).isEqualTo(before);
    }

    @Test
    void shouldEraseTheSameWorkInEachWorkspaceThatATransactionNames() {
        var erased = new ArrayList<Scenario>();
        for (int i = 0; i < 2; i++) {
            admit(review(0), answer("unclear", ada));
            erased.add(scenario);
            enter(data.inAnotherWorkspace(scenario));
        }
        admit(review(0), answer("unclear", ada));
        var before = rowsOf(workspace);
        assertThat(before).containsEntry("review_check", 1L).containsEntry("finding", 1L);

        transactions.executeWithoutResult(_ -> {
            for (var one : erased)
                assertThat(checks.erase(
                                one.workspace().getId(), List.of(one.item().getId())))
                        .isPresent();
        });

        assertThat(erased)
                .allSatisfy(one -> assertThat(rowsOf(one.workspace().getId()))
                        .containsEntry("review_check", 0L)
                        .containsEntry("finding", 0L));
        assertThat(rowsOf(workspace)).isEqualTo(before);
    }

    @Test
    void shouldPurgeTheReviewsAndCriteriaOfOneWorkspaceOnly(@Autowired WorkspaceLifecycleService workspaces) {
        ended(start);
        dispute(inForce().id(), "ANSWER");
        var purged = scenario;
        enter(data.inAnotherWorkspace(scenario));
        ended(start);
        var before = rowsOf(workspace);
        assertThat(before)
                .containsEntry("finding", 1L)
                .hasEntrySatisfying("criterion", rows -> assertThat(rows).isPositive());

        purgeIdle(workspaces, purged.workspace().getWorkspaceSlug());

        assertThat(rowsOf(purged.workspace().getId()).values()).containsOnly(0L);
        assertThat(rowsOf(workspace)).isEqualTo(before);
    }

    /** A Review of the item that ended at this time, with one answer and its Finding. */
    private void ended(Instant at) {
        var review = data.activeReview(scenario, account, ReviewStatus.RUNNING, at, null);
        transaction(() -> admitted(review, answer("unclear", ada), at));
        jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=? WHERE id=?", Timestamp.from(at), review.getId());
    }

    @Test
    void shouldReplaceTheWordsOfAPersonInAnAnswerAndKeepTheReasonOfAnotherPerson(@Autowired AnswerText words) {
        admit(review(0), answer("unclear", ada));
        dispute(inForce().id(), "ANSWER");
        var mine = new ArrayList<String>();
        transaction(() -> {
            words.writtenBy(workspace, null, List.of(identity(ada)), mine::add);
            return true;
        });
        assertThat(mine).isNotEmpty().containsOnly("Fix this.");

        UnaryOperator<String> redact =
                text -> text.replace("Fix this.", "[erased]").replace("the line", "[erased]");
        assertThat(transaction(() -> words.replace(workspace, redact))).isPositive();

        assertThat(quotes()).containsExactly("Return early.");
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT reason FROM reviews.dispute WHERE workspace_id=?", String.class, workspace)))
                .containsExactly("It names the line.");
        assertThat(transaction(() -> words.replace(workspace, redact))).isZero();
    }

    @Test
    void shouldStoreAPathOfTheLongestKeyAndNameALongerOneOnlyAsNotChecked() {
        // Random text, because PostgreSQL compresses a repeated one. Each of these characters has three bytes.
        var key = "x"
                + new Random(7)
                        .ints(341, 0x4e00, 0x9fff)
                        .mapToObj(Character::toString)
                        .collect(Collectors.joining());
        assertThat(key.getBytes(StandardCharsets.UTF_8)).hasSize(1024);
        var path = new Place("changed_file", key);
        text.put(path, "return;");
        var said = answer(path, "clear", List.of(quote(path, ada)), ada);
        var all = said.coverage().getFirst();
        var partial = new RunAnswers(
                List.of(new Coverage(
                        all.criterionId(),
                        all.criterionVersionId(),
                        false,
                        List.of(path, Place.ITEM),
                        List.of(new Left(Place.ITEM, Gap.TOO_LARGE)))),
                said.answers(),
                said.claims(),
                said.digests());

        admit(review(0), partial);

        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT part_key FROM reviews.review_check WHERE item_id=?",
                        String.class,
                        scenario.item().getId())))
                .containsExactly(key);
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT reason FROM reviews.review_not_checked WHERE item_id=?",
                        String.class,
                        scenario.item().getId())))
                .containsExactly("TOO_LARGE");
    }

    private PersonIdentity identity(long person) {
        return transaction(() -> jdbc.queryForObject(
                "SELECT server_id,provider_user_key FROM provider_user WHERE id=?",
                (row, _) -> new PersonIdentity(row.getLong(1), row.getString(2), null),
                person));
    }

    /** Exports the rows of the person, erases them, and returns what was exported. */
    private List<JsonNode> erase(ReviewPeoplePersonDataCatalog catalog, String name, PersonScope person) {
        var store = catalog.contributors().stream()
                .filter(one -> one.store().equals(name))
                .findFirst()
                .orElseThrow();
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofPerson(person.accountId(), person.identities());
            var rows = store.select(person);
            var exported = PersonDataBundles.records(store, rows, person);
            assertThat(store.erase(rows, person)).isPositive();
            assertThat(store.select(person).rows()).isEmpty();
            return List.copyOf(exported);
        }));
    }

    private List<String> quotes() {
        return transaction(() -> jdbc.queryForList("""
                SELECT DISTINCT quote FROM reviews.evidence WHERE workspace_id=? AND quote IS NOT NULL
                """, String.class, workspace));
    }

    private Proof searched(long item, String words) {
        return new Proof(
                "SEARCH",
                false,
                item,
                scenario.item().getActingConnectionId(),
                "v1",
                "changed_file",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                words,
                null,
                4,
                List.of());
    }

    @Test
    void shouldShowTheAnswersToWhoCanOpenTheWorkAndLetAnAdminCorrectOne(
            @Autowired MonitoredPullRequestData monitored,
            @Autowired WebTestClient http,
            @Autowired ReviewPeoplePersonDataCatalog catalog) {
        long elsewhere = data.onOtherWork(scenario).item().getId();
        scenario = monitored.of(scenario);
        var review = transaction(() -> review(1));
        var closed = new Proof(
                "LOCATION",
                false,
                elsewhere,
                scenario.item().getActingConnectionId(),
                "v1",
                "changed_file",
                "src/Hidden.java",
                "NEW",
                1,
                1,
                "Hidden words.",
                null,
                null,
                null,
                null,
                null,
                null,
                List.of());
        var said = answer("unclear", List.of(quote(FIRST, ada), closed, searched(elsewhere, "hidden phrase")), ada);
        var first = said.answers().getFirst();
        admit(review, said);
        long author = Objects.requireNonNull(data.member(workspace).getId());
        String member = "mock-jwt-member-" + author;
        String admin = ReviewIntegrationData.memberToken(scenario);
        String reviews = reviews();
        String answers = reviews + review.getId() + "/answers";
        // Nobody could prove yet who can open the work.
        get(http, member, answers).expectStatus().isNotFound().expectBody(Void.class);
        openToMembers();
        get(http, member, answers)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.criteria[0].question")
                .isEqualTo("Does the comment say what to change?")
                .jsonPath("$.criteria[0].options[0].interpretation")
                .isEqualTo("NOT_MET")
                .jsonPath("$.criteria[0].checks[0].optionKey")
                .isEqualTo("unclear")
                .jsonPath("$.criteria[0].checks[0].people[0].name")
                .isEqualTo("ada")
                .jsonPath("$.criteria[0].checks[0].evidence[0].quote")
                .isEqualTo("Fix this.")
                .jsonPath("$.criteria[0].checks[0].evidence[1]['kind','open']")
                .isEqualTo(Map.of("kind", "LOCATION", "open", false))
                .jsonPath("$.criteria[0].checks[0].evidence[2]['kind','open']")
                .isEqualTo(Map.of("kind", "SEARCH", "open", false))
                .jsonPath("$.criteria[0].checks[0].evidence[1:3]"
                        + "['partType','partKey','startLine','endLine','quote','searchedFor','searchedCount']")
                .isEqualTo(List.of(Map.of(), Map.of()))
                .jsonPath("$.findings[0].explains[0]")
                .isEqualTo(first.id().toString())
                .jsonPath("$.findings[0].partKey")
                .isEqualTo("1")
                .jsonPath("$.findings[0].basis[0].slug")
                .isEqualTo(scenario.practice().key());

        send(http, HttpMethod.POST, member, reviews + "disputes", """
                {"target":"%s","about":"CLAIM","reason":"It names the line."}""".formatted(first.id()))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        send(http, HttpMethod.POST, member, reviews + "disputes", """
                {"target":"%s","about":"ANSWER","reason":"It names the line."}""".formatted(first.id()))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        var dispute = transaction(() -> Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM reviews.dispute WHERE check_id=?", UUID.class, first.id())));
        String decision = """
                {"decision":"CORRECTED","reason":"The line is the thing to change.",
                 "answer":{"status":"ANSWERED","optionKey":"clear"},"withdrawnFindings":["%s"]}
                """.formatted(explaining(first.id()));
        send(http, HttpMethod.PATCH, member, reviews + "disputes/" + dispute, decision)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        send(http, HttpMethod.PATCH, admin, reviews + "disputes/" + dispute, decision)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        send(http, HttpMethod.PATCH, admin, reviews + "disputes/" + dispute, decision)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This dispute changed after you opened it. Look at it again.");
        http.delete()
                .uri(reviews + "disputes/" + dispute)
                .headers(h -> h.setBearerAuth(member))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
        get(http, member, answers)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.criteria[0].checks.length()")
                .isEqualTo(1)
                .jsonPath("$.criteria[0].checks[0].optionKey")
                .isEqualTo("clear")
                .jsonPath("$.criteria[0].checks[0].fromPerson")
                .isEqualTo(true)
                .jsonPath("$.criteria[0].checks[0].before.optionKey")
                .isEqualTo("unclear")
                .jsonPath("$.criteria[0].checks[0].disputes[0].own")
                .isEqualTo(true)
                .jsonPath("$.criteria[0].checks[0].disputes[0].decision")
                .isEqualTo("CORRECTED")
                .jsonPath("$.findings[0].state")
                .isEqualTo("WITHDRAWN")
                .jsonPath("$.findings[0].explains.length()")
                .isEqualTo(1);
        // The refused second decision told nobody.
        assertThat(events.of(FindingsDecided.class, FindingsDecided::disputeId, dispute))
                .singleElement()
                .satisfies(one ->
                        assertThat(one.findings()).extracting(FindingNews::news).containsExactly(News.WITHDRAWN));

        assertThat(erase(catalog, "dispute_created_actor", new PersonScope(author, List.of(), List.of())))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("reason").asString()).isEqualTo("It names the line.");
                    assertThat(row.has("decision_reason")).isFalse();
                });
        var afterErasure = onlyDispute(http, admin, review.getId() + "/answers");
        assertThat(afterErasure.author()).isNull();
        assertThat(afterErasure.reason()).isNull();
        assertThat(afterErasure.decisionReason()).isEqualTo("The line is the thing to change.");
        assertThat(erase(catalog, "dispute_decided_actor", new PersonScope(account, List.of(), List.of())))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("decision_reason").asString()).isEqualTo(afterErasure.decisionReason());
                    assertThat(row.has("reason")).isFalse();
                });
        assertThat(onlyDispute(http, admin, review.getId() + "/answers").decisionReason())
                .isEqualTo("[erased]");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveADisputeOpenWhenTheDecisionIsForTheOtherKindOfTarget(
            boolean finding, @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        admit(review(1), answer("unclear", ada));
        openToMembers();
        var check = inForce().id();
        var id = finding ? disputeFinding(explaining(check)) : dispute(check, "ANSWER");
        String path = reviews() + "disputes/" + id;
        String admin = ReviewIntegrationData.memberToken(scenario);
        String decision = """
                {"decision":"%s","reason":"The example does not apply."}""";

        send(http, HttpMethod.PATCH, admin, path, decision.formatted(finding ? "CRITERION_UNCLEAR" : "WITHDRAWN"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        send(http, HttpMethod.PATCH, admin, path, decision.formatted(finding ? "WITHDRAWN" : "CRITERION_UNCLEAR"))
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseADecisionForTheOtherKindOfTargetInTheDatabase(boolean finding) {
        admit(review(1), answer("unclear", ada));
        var check = inForce().id();
        var id = finding ? disputeFinding(explaining(check)) : dispute(check, "ANSWER");
        String decision = finding ? "CRITERION_UNCLEAR" : "WITHDRAWN";

        assertThatExceptionOfType(DataIntegrityViolationException.class)
                .isThrownBy(() -> transaction(() -> jdbc.update("""
                        UPDATE reviews.dispute SET decision=?,decision_reason='The example does not apply.',
                            decided_by_id=?,decided_at=now() WHERE workspace_id=? AND id=?
                        """, decision, account, workspace, id)))
                .withMessageContaining("ck_dispute_decision");
    }

    @Test
    void shouldShowWhoDisputedAndWhyToEveryReaderUntilTheAuthorTakesItBack(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        var review = transaction(() -> review(1));
        admit(review, answer("unclear", List.of(quote(FIRST, ada)), ada));
        openToMembers();
        String author = "mock-jwt-member-" + data.member(workspace).getId();
        String other = "mock-jwt-member-" + data.member(workspace).getId();
        String admin = ReviewIntegrationData.memberToken(scenario);
        String path = review.getId() + "/answers";
        send(http, HttpMethod.POST, author, reviews() + "disputes", """
                {"target":"%s","about":"ANSWER","reason":"It names the line."}""".formatted(
                                inForce().id()))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        var own = onlyDispute(http, author, path);
        assertThat(own.own()).isTrue();
        for (String reader : List.of(other, admin)) {
            var seen = onlyDispute(http, reader, path);
            assertThat(seen.own()).isFalse();
            assertThat(seen.reason()).isEqualTo("It names the line.");
            assertThat(seen.author()).isNotNull().isEqualTo(own.author());
        }

        String dispute = reviews() + "disputes/" + own.id();
        for (String stranger : List.of(other, admin))
            http.delete()
                    .uri(dispute)
                    .headers(h -> h.setBearerAuth(stranger))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        // A person who can no longer read the work can still take back their own words.
        closeToMembers();
        get(http, author, reviews() + path).expectStatus().isNotFound().expectBody(Void.class);
        send(http, HttpMethod.PATCH, admin, dispute, """
                {"decision":"STANDS","reason":"The example still applies."}""")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        http.delete()
                .uri(dispute)
                .headers(h -> h.setBearerAuth(author))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        openToMembers();
        assertThat(read(http, other, path, ReviewAnswersDTO.class)
                        .criteria()
                        .getFirst()
                        .checks()
                        .getFirst()
                        .disputes())
                .isEmpty();
    }

    @Test
    void shouldListTheAnswersOfAQuestionAndItsFindingsToWhoCanOpenTheWork(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        openToMembers();
        published.competency(workspace, "a-skill");
        var slug = scenario.practice().key();
        workflow = published.publish(
                workspace,
                "review-comments",
                2,
                CRITERIA.replace("\"learning\":[\"the-practice\"]", "\"learning\":[\"a-skill\"]")
                        .replace("the-practice", slug));
        admit(transaction(() -> review(1)), answer("unclear", me()));
        String owner = ReviewIntegrationData.memberToken(scenario);
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        String everyone = "?work=EVERYONE";
        long id = workflow.criterion("comment-clarity").id();

        var own =
                inReviews(http, owner, "questions?work=MINE", new ParameterizedTypeReference<ReviewQuestionsDTO>() {});
        assertThat(own.questions()).singleElement().satisfies(question -> {
            assertThat(question.id()).isEqualTo(id);
            assertThat(question.asked()).isTrue();
            assertThat(question.basedOn()).containsExactly(slug);
            assertThat(question.relevantTo()).containsExactly("a-skill");
            assertThat(question.work()).isEqualTo(new QuestionCountsDTO(0, 0, 1, 0, 0, null));
            assertThat(question.status()).isEqualTo(Status.NOT_ENOUGH_YET);
        });
        assertThat(own.entries())
                .extracting(ReviewedEntryDTO::key, ReviewedEntryDTO::findings)
                .containsExactlyInAnyOrder(tuple(slug, 1), tuple("a-skill", 1));
        assertThat(own.otherFindings()).isZero();
        var all = inReviews(
                http, member, "questions" + everyone, new ParameterizedTypeReference<ReviewQuestionsDTO>() {});
        assertThat(all.questions()).singleElement().satisfies(question -> {
            assertThat(question.work()).isEqualTo(new QuestionCountsDTO(0, 0, 1, 0, 0, 0));
            assertThat(question.status()).as("a status is about one person").isNull();
        });
        assertThat(findings(http, member, everyone + "&entry=a-skill").content())
                .singleElement()
                .satisfies(finding -> {
                    assertThat(finding.statement()).isEqualTo("The comment does not say what to change.");
                    assertThat(finding.explainsCheck()).isTrue();
                });
        assertThat(findings(http, member, "?work=MINE").content()).isEmpty();
        get(http, member, inReviews("findings" + everyone + "&entry=unknown"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        answered = start.plus(1, ChronoUnit.HOURS);
        admit(transaction(() -> review(2)), answer("clear", me()));
        var first = answers(http, member, id, everyone + "&size=1");
        assertThat(first.content())
                .extracting(QuestionCheckDTO::answer, QuestionCheckDTO::endReason)
                .containsExactly(tuple("Clear", null));
        var second = answers(http, member, id, everyone + "&size=1&cursor=" + first.nextCursor());
        assertThat(second.content())
                .extracting(QuestionCheckDTO::answer, QuestionCheckDTO::endReason)
                .containsExactly(tuple("Unclear", AnswerEnd.REPLACED));
        assertThat(second.nextCursor()).isNull();

        closeToMembers();
        assertThat(answers(http, member, id, everyone).content()).isEmpty();
        assertThat(findings(http, member, everyone).content()).isEmpty();
        assertThat(answers(http, owner, id, "?work=MINE").content())
                .as("what is about the reader stays theirs")
                .hasSize(2);
    }

    @Test
    void shouldNotLetAnAdminSelectAnotherPersonsQuestionsOrFindings(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        openToMembers();
        var admin = ReviewIntegrationData.memberToken(scenario);
        var other = data.member(workspace);
        long colleague = Objects.requireNonNull(other.getId());
        data.linkToGitHub(new Scenario(scenario.workspace(), other, scenario.practice(), scenario.item()));
        var mine = found("unclear", me());
        scenario = monitored.another(scenario);
        var theirs = found("clear", author(colleague));
        String target = "&personId=" + colleague;
        var type = new ParameterizedTypeReference<ReviewQuestionsDTO>() {};
        var own = inReviews(http, admin, "questions?work=MINE" + target, type);
        assertThat(own.questions())
                .singleElement()
                .satisfies(
                        question -> assertThat(question.work()).isEqualTo(new QuestionCountsDTO(0, 0, 1, 0, 0, null)));
        var all = inReviews(http, admin, "questions?work=EVERYONE" + target, type);
        assertThat(all.questions()).singleElement().satisfies(question -> {
            assertThat(question.work()).isEqualTo(new QuestionCountsDTO(1, 0, 1, 0, 0, 0));
            assertThat(question.status()).isNull();
            assertThat(question.change()).isNull();
        });
        var id = workflow.criterion("comment-clarity").id();
        assertThat(answers(http, admin, id, "?work=EVERYONE" + target).content())
                .extracting(QuestionCheckDTO::reviewId)
                .containsExactlyInAnyOrder(mine.getId(), theirs.getId());
        assertThat(findings(http, admin, "?work=MINE" + target).content())
                .extracting(OpenFindingDTO::reviewId)
                .containsExactly(mine.getId());
        for (String page : List.of("questions", "findings")) {
            get(http, admin, inReviews(page + "?work=EVERYONE" + target))
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$..person")
                    .doesNotExist()
                    .jsonPath("$..personId")
                    .doesNotExist()
                    .jsonPath("$..developer")
                    .doesNotExist();
        }
    }

    @Test
    void shouldReadMyQuestionsAnswersFindingsAndReviewsAtAFixedStatementCount(
            @Autowired MonitoredPullRequestData monitored,
            @Autowired WebTestClient http,
            @Autowired SqlRequestTrace requests) {
        scenario = monitored.of(scenario);
        openToMembers();
        long writer = me();
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 2; i++) {
            if (i > 0) scenario = monitored.another(scenario);
            ids.add(found("unclear", writer).getId());
        }
        var few = personalReadCosts(http, requests, ids);
        for (int i = 2; i < 32; i++) {
            scenario = monitored.another(scenario);
            ids.add(found("unclear", writer).getId());
        }
        assertThat(personalReadCosts(http, requests, ids)).isEqualTo(few);
    }

    private Map<String, Long> personalReadCosts(WebTestClient http, SqlRequestTrace requests, List<UUID> expected) {
        String reader = ReviewIntegrationData.memberToken(scenario);
        long question = workflow.criterion("comment-clarity").id();
        String mine = "?work=MINE&size=32";
        var questions = requests.measure(
                http,
                client -> inReviews(
                        client,
                        reader,
                        "questions?work=MINE",
                        new ParameterizedTypeReference<ReviewQuestionsDTO>() {}));
        assertThat(questions.value().questions())
                .singleElement()
                .satisfies(one -> assertThat(one.work().notMet()).isEqualTo(expected.size()));
        var checks = requests.measure(http, client -> answers(client, reader, question, mine));
        assertThat(checks.value().content())
                .extracting(QuestionCheckDTO::reviewId)
                .containsExactlyInAnyOrderElementsOf(expected);
        var open = requests.measure(http, client -> findings(client, reader, mine));
        assertThat(open.value().content())
                .extracting(OpenFindingDTO::reviewId)
                .containsExactlyInAnyOrderElementsOf(expected);
        var path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/my-reviews?size=32";
        var reviews = requests.measure(
                http,
                client -> Objects.requireNonNull(get(client, reader, path)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody()));
        assertThat(reviews.value()
                        .path("content")
                        .valueStream()
                        .map(row -> UUID.fromString(row.path("reviewId").asString()))
                        .toList())
                .containsExactlyInAnyOrderElementsOf(expected);
        return Map.of(
                "questions",
                questions.statements(),
                "answers",
                checks.statements(),
                "findings",
                open.statements(),
                "reviews",
                reviews.statements());
    }

    @Test
    void shouldShowOnlyMyAnswersForThisItemWhileICanOpenIt(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        openToMembers();
        String reader = ReviewIntegrationData.memberToken(scenario);
        String colleague = "mock-jwt-member-" + data.member(workspace).getId();
        var item = scenario.item().getId();
        var path = "items/" + item + "/checks";
        var type = new ParameterizedTypeReference<CursorPageDTO<QuestionCheckDTO>>() {};
        var earlier = found("unclear", me());
        answered = start.plus(1, ChronoUnit.HOURS);
        var later = transaction(() -> review(2));
        admit(later, answer("clear", me()));
        var other = monitored.another(scenario).item().getId();
        assertThat(inReviews(http, reader, "items/" + other + "/checks", type).content())
                .isEmpty();
        assertThat(inReviews(http, colleague, path + "?work=EVERYONE", type).content())
                .isEmpty();
        var first = inReviews(http, reader, path + "?size=1", type);
        assertThat(first.content()).extracting(QuestionCheckDTO::reviewId).containsExactly(later.getId());
        assertThat(first.content().getFirst().reviewedAt())
                .isCloseTo(later.getCreatedAt(), within(1, ChronoUnit.MILLIS));
        assertThat(inReviews(http, reader, path + "?currentOnly=true", type).content())
                .extracting(QuestionCheckDTO::reviewId)
                .containsExactly(later.getId());
        var next = inReviews(http, reader, path + "?size=1&cursor=" + first.nextCursor(), type);
        assertThat(next.content()).extracting(QuestionCheckDTO::reviewId).containsExactly(earlier.getId());
        assertThat(next.nextCursor()).isNull();
        get(http, reader, inReviews(path + "?size=101")).expectStatus().isBadRequest();
        get(http, reader, inReviews(path + "?cursor=invalid")).expectStatus().isBadRequest();
        closeToMembers();
        var closed = inReviews(http, reader, path + "?size=1", type);
        assertThat(closed.content()).isEmpty();
        assertThat(closed.nextCursor()).isNull();
    }

    private CursorPageDTO<QuestionCheckDTO> answers(WebTestClient http, String reader, long question, String query) {
        return inReviews(
                http, reader, "questions/" + question + "/checks" + query, new ParameterizedTypeReference<>() {});
    }

    private CursorPageDTO<OpenFindingDTO> findings(WebTestClient http, String reader, String query) {
        return inReviews(http, reader, "findings" + query, new ParameterizedTypeReference<>() {});
    }

    private String inReviews(String path) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/reviews/" + path;
    }

    private <T> T inReviews(WebTestClient http, String reader, String path, ParameterizedTypeReference<T> type) {
        return Objects.requireNonNull(get(http, reader, inReviews(path))
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void shouldGiveEachAuthorOnlyTheirTwoAnswersOnTheSameWork(
            @Autowired MonitoredPullRequestData monitored, @Autowired JdbcClient readerSql) {
        scenario = monitored.of(scenario);
        var other = data.member(workspace);
        long colleague = Objects.requireNonNull(other.getId());
        data.linkToGitHub(new Scenario(scenario.workspace(), other, scenario.practice(), scenario.item()));
        long alice = me();
        long bob = author(colleague);
        var places = List.of(FIRST, SECOND, new Place("comment", "3"), new Place("comment", "4"));
        for (var place : places) text.put(place, "Comment " + place.partKey());
        var replies = new ArrayList<RunAnswers>();
        for (var place : places) {
            long writer = replies.size() % 2 == 0 ? alice : bob;
            replies.add(answer(place, "clear", List.of(quote(place, writer)), writer));
        }
        var criterion = workflow.criterion("comment-clarity");
        var review = transaction(() -> review(1));
        var answers =
                replies.stream().flatMap(reply -> reply.answers().stream()).toList();
        admit(
                review,
                new RunAnswers(
                        List.of(new Coverage(criterion.id(), criterion.versionId(), true, places, List.of())),
                        answers,
                        List.of(),
                        replies.getFirst().digests()));
        transaction(() -> jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                review.getId()));
        var activity = new ActivityAnswerAssertions(
                readerSql, workspace, scenario.item().getId());
        for (long reader : List.of(account, colleague)) {
            int first = reader == account ? 0 : 1;
            transaction(() -> {
                activity.onlyOwnAnswers(
                        reader, answers.get(first).id(), answers.get(first + 2).id());
                return true;
            });
        }
    }

    @Test
    void shouldCountOnlyTheReadersAnswersOnTheWorkAndNeverTreatAnUnknownAuthorAsTheWork(
            @Autowired MonitoredPullRequestData monitored, @Autowired JdbcClient readerSql) {
        scenario = monitored.of(scenario);
        long colleague = Objects.requireNonNull(data.member(workspace).getId());
        var personal = found("unclear", me());
        var activity = new ActivityAnswerAssertions(
                readerSql, workspace, scenario.item().getId());
        transaction(() -> jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                personal.getId()));
        transaction(() -> {
            activity.supportedWithoutRun(account, "Does the comment say what to change?", "Unclear");
            activity.none(colleague, false);
            activity.none(colleague, true);
            return true;
        });
        var unknown = transaction(() -> review(2));
        admit(unknown, answer("clear", ben));
        transaction(() -> jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                unknown.getId()));
        transaction(() -> {
            activity.none(colleague, false);
            return true;
        });
    }

    @Test
    void shouldCompareOnlyWhatTheMemberCanOpenWithThePreviousReviewOfThisWorkflow(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        var first = transaction(() -> review(1));
        admit(first, answer("unclear", ada));
        var member = "mock-jwt-member-" + data.member(workspace).getId();
        String path = first.getId() + "/comparison";
        get(http, member, reviews() + path).expectStatus().isNotFound().expectBody(Void.class);
        openToMembers();
        var initial =
                read(http, member, path, ReviewComparisonDTO.class).workflows().getFirst();
        assertThat(initial.previous()).isNull();
        assertThat(initial.questions()).isEmpty();
        assertThat(initial.findings()).isEmpty();

        transaction(() -> jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                first.getId()));
        var second = transaction(() -> review(2));
        admit(second, answer("clear", ben));
        var result = read(http, member, second.getId() + "/comparison", ReviewComparisonDTO.class);
        assertThat(result.workflows()).singleElement().satisfies(workflow -> {
            assertThat(workflow.key()).isEqualTo("review-comments");
            assertThat(Objects.requireNonNull(workflow.previous()).reviewId()).isEqualTo(first.getId());
            assertThat(workflow.questions()).singleElement().satisfies(question -> {
                assertThat(question.changedAnswers()).isOne();
                assertThat(question.changes()).singleElement().satisfies(change -> {
                    assertThat(change.change()).isEqualTo(AnswerChange.ANSWER_CHANGED);
                    assertThat(Objects.requireNonNull(change.before()).label()).isEqualTo("Unclear");
                    assertThat(Objects.requireNonNull(change.after()).interpretation())
                            .isEqualTo(Interpretation.MET);
                });
            });
            assertThat(workflow.findings())
                    .singleElement()
                    .satisfies(finding -> assertThat(finding.change()).isEqualTo(FindingChange.NOT_CHECKED));
        });
    }

    @Test
    void shouldTellErasedWordsFromAPlaceThatNeverHadAny(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http, @Autowired AnswerText words) {
        scenario = monitored.of(scenario);
        long item = Objects.requireNonNull(scenario.item().getId());
        long linked = monitored.another(scenario).item().getId();
        var review = transaction(() -> review(1));
        var unquoted = new Proof(
                "LOCATION",
                false,
                item,
                scenario.item().getActingConnectionId(),
                "v1",
                SECOND.partType(),
                SECOND.partKey(),
                null,
                1,
                1,
                null,
                null,
                null,
                digest(SECOND),
                null,
                null,
                null,
                List.of());
        admit(review, answer("clear", List.of(quote(FIRST, ada), unquoted, searched(linked, "retry")), ada));
        openToMembers();
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        String path = review.getId() + "/answers";
        Supplier<List<Boolean>> erased =
                () -> read(http, member, path, ReviewAnswersDTO.class)
                        .criteria()
                        .getFirst()
                        .checks()
                        .getFirst()
                        .evidence()
                        .stream()
                        .map(WorkEvidenceDTO::quoteErased)
                        .toList();
        assertThat(erased.get()).containsExactly(false, false, false);

        transaction(() -> words.replace(workspace, text -> text.replace("Fix this.", "[erased]")));

        assertThat(erased.get()).containsExactly(true, false, false);
    }

    @Test
    void shouldShowAQuoteOnlyThroughTheConnectionThatSuppliedIt(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        var linked = monitored.another(scenario);
        long first = Objects.requireNonNull(scenario.item().getActingConnectionId());
        monitored.alsoThroughAnother(scenario, linked);
        var review = transaction(() -> review(1));
        var said = answer(
                "unclear", List.of(quote(FIRST, ada), searched(linked.item().getId(), "retry")), ada);
        var measured = measured(said.answers().getFirst(), linked.item().getId(), "It retries.", ada);
        admit(review, new RunAnswers(said.coverage(), List.of(measured), said.claims(), said.digests()));
        openToMembers();
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        Supplier<ReviewAnswersDTO> shown =
                () -> read(http, member, review.getId() + "/answers", ReviewAnswersDTO.class);
        Supplier<RecordedCheckDTO> check =
                () -> shown.get().criteria().getFirst().checks().getFirst();
        assertThat(check.get().requirement()).isEqualTo("It retries.");
        assertThat(check.get().evidence())
                .extracting(WorkEvidenceDTO::open, WorkEvidenceDTO::quote, WorkEvidenceDTO::searchedFor)
                .containsExactly(tuple(true, "Fix this.", null), tuple(true, null, "retry"));

        // The second connection still opens the same work.
        closeThrough(first);
        closed(check.get(), shown.get());

        jdbc.update(
                "DELETE FROM github.connected_repository WHERE workspace_id=? AND connection_id=?", workspace, first);
        assertThat(jdbc.update("DELETE FROM connection WHERE workspace_id=? AND id=?", workspace, first))
                .isOne();
        closed(check.get(), shown.get());
        assertThat(quotes())
                .as("The words go with the connection, and the place stays")
                .isEmpty();
        assertThat(transaction(() -> jdbc.queryForObject("""
                SELECT count(*) FROM reviews.evidence WHERE workspace_id=? AND quoted AND item_id IS NOT NULL
                """, Integer.class, workspace)))
                .isPositive();

        // A run that read through the connection before it went stores the place, and no words.
        transaction(() -> jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                review.getId()));
        admit(transaction(() -> review(2)), answer("clear", ada));
        assertThat(quotes()).isEmpty();
    }

    /** The answer stays, and each place says that the reader cannot open it. It never says that the words are missing. */
    private static void closed(RecordedCheckDTO check, ReviewAnswersDTO shown) {
        assertThat(check.optionKey()).isEqualTo("unclear");
        assertThat(check.requirement()).isNull();
        assertThat(Stream.concat(
                        check.evidence().stream(),
                        shown.findings().stream().flatMap(finding -> finding.evidence().stream())))
                .hasSize(3)
                .allSatisfy(place -> {
                    assertThat(place.open()).isFalse();
                    assertThat(place.quote()).isNull();
                    assertThat(place.searchedFor()).isNull();
                    assertThat(place.quoteErased()).isFalse();
                });
    }

    @Test
    void shouldShowEachReviewItsOwnVersionOfAFindingAndNameTheNewerOne(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        long linked = monitored.another(scenario).item().getId();
        openToMembers();
        var first = transaction(() -> review(1));
        String head = "b".repeat(40);
        String version = "change:v1:" + "a".repeat(40) + ":" + head + ":" + "c".repeat(64);
        admit(first, answer("unclear", List.of(quote(FIRST, ada, version), searched(linked, "retry")), ada));
        var earlier = explaining(inForce().id());
        var second = transaction(() -> review(2));
        admit(
                second,
                naming(
                        answer(SECOND, "unclear", List.of(quote(SECOND, ada)), ada),
                        told().getFirst(),
                        "It names no line."));
        published.practice(workspace, scenario.practice().key(), "A later name", "Later words.");
        String member = "mock-jwt-member-" + data.member(workspace).getId();

        var before = read(http, member, first.getId() + "/answers", ReviewAnswersDTO.class);
        var after = read(http, member, second.getId() + "/answers", ReviewAnswersDTO.class);

        var later = after.findings().getFirst();
        assertThat(after.findings()).hasSize(1);
        assertThat(later.statement()).isEqualTo("It names no line.");
        assertThat(later.partKey()).isEqualTo("2");
        assertThat(later.evidence()).extracting(WorkEvidenceDTO::quote).containsExactly("Return early.");
        assertThat(later.now()).isNull();
        assertThat(before.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.id()).isEqualTo(later.id());
            assertThat(finding.versionId()).isEqualTo(earlier);
            assertThat(finding.statement()).isEqualTo("The comment does not say what to change.");
            assertThat(finding.partKey()).isEqualTo("1");
            assertThat(finding.basis()).extracting("name").containsExactly("Clear words");
            assertThat(finding.learning()).extracting("name").containsExactly("Clear words");
            assertThat(finding.evidence()).extracting(WorkEvidenceDTO::quote).containsExactly("Fix this.");
            assertThat(finding.now())
                    .isEqualTo(new NewerFindingDTO(later.versionId(), FindingState.ACTIVE, "It names no line.", false));
        });
        // The same path can exist in two items, so the page must know which one is meant.
        assertThat(before.criteria().getFirst().checks().getFirst().evidence())
                .extracting(WorkEvidenceDTO::open, WorkEvidenceDTO::ofReviewedWork, WorkEvidenceDTO::version)
                .containsExactly(tuple(true, true, head), tuple(true, false, "v1"));
    }

    @Test
    void shouldNameAnEarlierAnswerInItsOwnWordsAndCountWhatNobodySelected(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        openToMembers();
        admit(transaction(() -> review(1)), answer("unclear", ada));
        workflow = published.publish(
                workspace,
                "review-comments",
                2,
                CRITERIA.replace("the-practice", scenario.practice().key())
                        .replace("\"label\":\"Unclear\"", "\"label\":\"Vague\""));
        var said = answer("clear", ada);
        var all = said.coverage().getFirst();
        var left = List.of(
                new Left(SECOND, Gap.NOT_SELECTED),
                new Left(new Place("comment", "3"), Gap.NOT_SELECTED),
                new Left(new Place("comment", "4"), Gap.WITHHELD));
        var second = transaction(() -> review(2));
        admit(
                second,
                new RunAnswers(
                        List.of(new Coverage(
                                all.criterionId(),
                                all.criterionVersionId(),
                                true,
                                Stream.concat(
                                                all.places().stream(),
                                                left.stream().map(Left::place))
                                        .toList(),
                                left)),
                        said.answers(),
                        said.claims(),
                        said.digests()));

        var shown = read(
                        http,
                        "mock-jwt-member-" + data.member(workspace).getId(),
                        second.getId() + "/answers",
                        ReviewAnswersDTO.class)
                .criteria()
                .getFirst();

        assertThat(shown.options()).extracting(AnswerOptionDTO::label).containsExactly("Vague", "Clear");
        assertThat(shown.checks())
                .singleElement()
                .satisfies(check -> assertThat(check.before())
                        .extracting(EarlierAnswerDTO::optionKey, EarlierAnswerDTO::label)
                        .containsExactly("unclear", "Unclear"));
        assertThat(shown.notChecked())
                .containsExactlyInAnyOrder(
                        new NotCheckedDTO(NotCheckedReason.NOT_SELECTED, 2),
                        new NotCheckedDTO(NotCheckedReason.NOT_REVIEWED, 1));
    }

    private DisputeDTO onlyDispute(WebTestClient http, String token, String path) {
        var checks = read(http, token, path, ReviewAnswersDTO.class)
                .criteria()
                .getFirst()
                .checks();
        assertThat(checks.getFirst().disputes()).hasSize(1);
        return checks.getFirst().disputes().getFirst();
    }

    @Test
    void shouldShowNoKeyAndNoRequirementOfWorkThatTheReaderCannotOpen(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        long elsewhere = data.onOtherWork(scenario).item().getId();
        scenario = monitored.of(scenario);
        String words = "Use glpat-" + "a1B2c3D4e5F6g7H8i9J0 here.";
        text.put(FIRST, words);
        var review = transaction(() -> review(1));
        var given = answer("clear", ada);
        var open = given.answers().getFirst();
        admit(
                review,
                new RunAnswers(
                        given.coverage(),
                        List.of(
                                measured(open, scenario.item().getId(), words, ada),
                                measured(open, elsewhere, "It retries.", ada)),
                        List.of(),
                        given.digests()));
        openToMembers();
        String member = "mock-jwt-member-" + data.member(workspace).getId();

        var shown = read(http, member, review.getId() + "/answers", ReviewAnswersDTO.class);

        var checks = shown.criteria().getFirst().checks();
        assertThat(checks)
                .extracting(RecordedCheckDTO::requirement)
                .containsExactlyInAnyOrder("Use glpat-*** here.", null);
        assertThat(checks)
                .flatExtracting(RecordedCheckDTO::evidence)
                .extracting(WorkEvidenceDTO::quote)
                .containsOnly("Use glpat-*** here.");
    }

    /** The same answer, measured against a sentence of this item. */
    private Answer measured(Answer answer, long item, String sentence, Long... writers) {
        return new Answer(
                UUID.randomUUID(),
                answer.criterionId(),
                answer.criterionVersionId(),
                answer.answerForm(),
                answer.place(),
                new Requirement(
                        CanonicalDigest.sha256Hex(sentence),
                        new Proof(
                                "LOCATION",
                                false,
                                item,
                                scenario.item().getActingConnectionId(),
                                "v1",
                                "description",
                                null,
                                null,
                                1,
                                1,
                                sentence,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                List.of(writers))),
                answer.status(),
                null,
                answer.optionKey(),
                null,
                null,
                null,
                answer.occurredAt(),
                answer.people(),
                answer.outputs(),
                answer.evidence(),
                answer.claims());
    }

    @ParameterizedTest
    @ValueSource(strings = {"about", "quoted"})
    void shouldKeepAnAnswerBackWhileItsPersonIsErasedAndCloseItWhenTheReaderLosesAccess(
            String person, @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        var review = transaction(() -> review(1));
        admit(review, answer("unclear", List.of(quote(FIRST, ada)), ben));
        openToMembers();
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        String path = review.getId() + "/answers";
        var shown = read(http, member, path, ReviewAnswersDTO.class);
        assertThat(shown.criteria().getFirst().checks()).hasSize(1);
        assertThat(shown.findings()).hasSize(1);

        var erased = identity(person.equals("about") ? ben : ada);
        jdbc.update("""
                INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)
                VALUES (gen_random_uuid(),?,?,'','ERASED')
                """, erased.serverId(), erased.subject());
        var during = read(http, member, path, ReviewAnswersDTO.class);
        assertThat(during.criteria())
                .singleElement()
                .satisfies(one -> assertThat(one.checks()).isEmpty());
        assertThat(during.findings()).isEmpty();

        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,
                    public_observation_at=NULL WHERE workspace_id=?
                """, workspace)).isOne();
        get(http, member, reviews() + path).expectStatus().isNotFound().expectBody(Void.class);
    }

    /** The author of the work in the tool, who is {@link #account} here. */
    private long me() {
        return author(account);
    }

    private long author(long accountId) {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id)
                SELECT server_id,provider_user_key,provider_team_id FROM identity WHERE account_id=?
                ON CONFLICT (server_id,provider_user_key,provider_team_id) DO UPDATE SET server_id=excluded.server_id
                RETURNING id
                """, Long.class, accountId)));
    }

    private Review found(String option, long person) {
        var review = transaction(() -> review(1));
        admit(review, answer(option, person));
        return review;
    }

    private Written written(List<Problem> problems) {
        return new Written(
                UUID.randomUUID(),
                workflow.criterion("comment-clarity").id(),
                problems.getLast().at(),
                problems.stream().map(Problem::check).collect(Collectors.toSet()));
    }

    /** Reads that a request makes after its membership check, in the workspace that the request binds. */
    @Nested
    class InARequest implements ServiceWorkspace {
        @Override
        public long serviceWorkspaceId() {
            return workspace;
        }

        @Test
        void shouldCallOnlyWorkThatDoesNotMeetTheQuestionAProblemAndEndItAfterThreeCleanPieces(
                @Autowired MonitoredPullRequestData monitored, @Autowired CriterionAnswers answered) {
            scenario = monitored.of(scenario);
            workflow = published.publish(
                    workspace,
                    "review-comments",
                    2,
                    CRITERIA.replace("the-practice", scenario.practice().key()).replace("""
                            {"key":"clear",""", """
                            {"key":"partly","label":"Partly","description":"In part.","interpretation":"PARTLY_MET"},
                            {"key":"clear","""));
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            long me = me();
            var first = found("unclear", me);
            var problems = answered.problems(workspace, account, criterion, start);
            assertThat(problems).singleElement().satisfies(problem -> {
                assertThat(problem.review()).isEqualTo(first.getId());
                assertThat(problem.item()).isEqualTo(scenario.item().getId());
                assertThat(problem.version())
                        .isEqualTo(workflow.criterion("comment-clarity").versionId());
                assertThat(problem.question()).isEqualTo("Does the comment say what to change?");
                assertThat(problem.answer()).isEqualTo("Unclear");
                assertThat(problem.backfill()).isFalse();
                assertThat(problem.findings())
                        .extracting(Conclusion::statement)
                        .containsExactly("The comment does not say what to change.");
            });
            long version = problems.getFirst().version();
            assertThat(answered.questions(workspace, List.of(version))).containsExactly(entry(version, question()));
            var written = written(problems);
            Supplier<Course> course = () -> Objects.requireNonNull(
                    answered.courses(workspace, account, List.of(written)).get(written.id()));
            assertThat(course.get()).isEqualTo(new Course(problems, Set.of(), List.of(), null, null));

            // Work that meets it in part is no problem and not clean. Work that somebody asked about shows no habit.
            scenario = monitored.another(scenario);
            found("partly", me);
            scenario = monitored.another(scenario);
            var asked = transaction(
                    () -> data.activeReview(scenario, account, ReviewStatus.RUNNING, start.plusSeconds(3600), account));
            admit(asked, answer("clear", me));
            assertThat(answered.problems(workspace, account, criterion, start)).isEqualTo(problems);
            assertThat(course.get().clean()).isEmpty();

            // A problem starts the count again.
            for (var option : List.of("clear", "clear", "unclear", "clear", "clear")) {
                scenario = monitored.another(scenario);
                found(option, me);
            }
            assertThat(answered.problems(workspace, account, criterion, start)).hasSize(2);
            assertThat(course.get().clean()).hasSize(2);
            assertThat(course.get().resolvedAt()).isNull();
            scenario = monitored.another(scenario);
            var last = found("clear", me);
            var end = Objects.requireNonNull(course.get().resolvedAt());
            assertThat(course.get().clean().getLast().review()).isEqualTo(last.getId());

            // Neither a later problem nor later clean work moves the end.
            for (var option : List.of("unclear", "clear")) {
                scenario = monitored.another(scenario);
                found(option, me);
            }
            assertThat(course.get().resolvedAt()).isEqualTo(end);
            assertThat(course.get().problems()).isEqualTo(problems);
        }

        /** What is written from a problem is stored, so there the whole Finding goes and not only the quote. */
        @Test
        void shouldTellAPersonAboutTheirWorkWithoutTheQuotesOfClosedWork(
                @Autowired MonitoredPullRequestData monitored,
                @Autowired OwnChecks own,
                @Autowired CriterionAnswers answered) {
            scenario = monitored.of(scenario);
            copied = monitored.elsewhere(scenario);
            openToMembers();
            admit(transaction(() -> review(1)), copying(FIRST, null, me()));
            var stored = inForce().id();
            long criterion = workflow.criterion("comment-clarity").id();
            var problems = answered.problems(workspace, account, criterion, start);
            var written = written(problems);
            Supplier<List<Said>> said =
                    () -> own.one(workspace, account, stored).orElseThrow().findings();
            Supplier<Course> course = () -> Objects.requireNonNull(
                    answered.courses(workspace, account, List.of(written)).get(written.id()));

            assertThat(said.get()).extracting(Said::statement).containsExactly(COPY);
            assertThat(problems.getFirst().findings())
                    .extracting(Conclusion::statement)
                    .containsExactly(COPY);
            closeTheCopied();
            assertThat(said.get())
                    .extracting(Said::statement, Said::explanation)
                    .containsExactly(tuple(COPY_WITHOUT_THE_CLOSED_WORDS, COPY_WITHOUT_THE_CLOSED_WORDS));
            assertThat(course.get().problems().getFirst().findings())
                    .extracting(Conclusion::statement)
                    .containsExactly(COPY_WITHOUT_THE_CLOSED_WORDS);
            assertThat(answered.problems(workspace, account, criterion, start))
                    .singleElement()
                    .satisfies(problem -> assertThat(problem.findings()).isEmpty());
        }

        @Test
        void shouldCloseAProblemThatWasCorrectedOrThatThePersonCanNoLongerOpen(
                @Autowired MonitoredPullRequestData monitored,
                @Autowired CriterionAnswers answered,
                @Autowired CriterionProblems announced,
                @Autowired SharedEventRecorder events) {
            scenario = monitored.of(scenario);
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            long me = me();
            var mine = scenario;
            scenario = monitored.another(mine);
            found("unclear", ben);
            scenario = mine;
            var review = found("unclear", me);
            var problems = answered.problems(workspace, account, criterion, start);
            assertThat(problems).hasSize(1);
            var check = problems.getFirst().check();
            var at = problems.getFirst().at();
            events.clear();
            transactions.executeWithoutResult(_ -> {
                owners.ofWorkspaceJob(workspace);
                announced.announce(workspace, review.getId(), at);
            });
            assertThat(events.of(CriterionNotMet.class, CriterionNotMet::workspaceId, workspace))
                    .containsExactly(new CriterionNotMet(workspace, account, criterion, check));
            assertThat(answered.problems(
                            workspace,
                            Objects.requireNonNull(data.member(workspace).getId()),
                            criterion,
                            start))
                    .isEmpty();
            assertThat(answered.problems(workspace, account, criterion, at.plusSeconds(1)))
                    .isEmpty();
            assertThat(answered.unmet(workspace, account, at)).containsExactly(criterion);
            assertThat(answered.unmet(workspace, account, at.plusSeconds(1))).isEmpty();

            var written = written(problems);
            Supplier<Course> course = () -> Objects.requireNonNull(
                    answered.courses(workspace, account, List.of(written)).get(written.id()));
            var gone = new Course(List.of(), Set.of(check), List.of(), null, null);
            closeToMembers();
            assertThat(course.get()).isEqualTo(gone);
            assertThat(answered.problems(workspace, account, criterion, start)).isEmpty();
            assertThat(answered.unmet(workspace, account, start))
                    .as("also a question about work that the person may not open")
                    .containsExactly(criterion);
            openToMembers();
            assertThat(course.get().problems()).isEqualTo(problems);

            correct(dispute(check, "ANSWER"), says("clear"));
            assertThat(course.get()).isEqualTo(gone);
            assertThat(answered.problems(workspace, account, criterion, start)).isEmpty();
            assertThat(answered.unmet(workspace, account, start)).isEmpty();

            // The work is as old as before, so it is no new problem.
            var now = Instant.now();
            correct(dispute(inForce().id(), "ANSWER"), says("unclear"));
            assertThat(answered.problems(workspace, account, criterion, start))
                    .singleElement()
                    .satisfies(problem -> assertThat(problem.at()).isEqualTo(at));
            assertThat(answered.problems(workspace, account, criterion, now)).isEmpty();
        }

        /** Only the routes of the editor show what a review of a board found, so no feedback on a practice starts from it. */
        @Test
        void shouldNotCallTheAnswerAboutABoardAProblemOfThePerson(
                @Autowired MonitoredPullRequestData monitored, @Autowired CriterionAnswers answered) {
            scenario = monitored.of(scenario);
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            var review = found("unclear", me());
            assertThat(answered.unmet(workspace, account, start)).containsExactly(criterion);

            // No release lets a review change its audience, so the owner of the table does it here.
            PostgreSQLTestContainer.ownerJdbc().execute("""
                    ALTER TABLE review DISABLE TRIGGER review_audience_fixed;
                    UPDATE review SET audience='BOARD',version_kind='SUBMITTED_VERSION' WHERE id='%s';
                    ALTER TABLE review ENABLE TRIGGER review_audience_fixed
                    """.formatted(review.getId()));

            assertThat(answered.unmet(workspace, account, start)).isEmpty();
            assertThat(answered.problems(workspace, account, criterion, start)).isEmpty();
        }

        @Test
        void shouldTellAPersonWhatReviewsSaidAboutTheirWorkAndQuoteOnlyWhatTheyCanOpen(
                @Autowired MonitoredPullRequestData monitored, @Autowired OwnChecks own) {
            scenario = monitored.of(scenario);
            openToMembers();
            text.put(FIRST, "Use glpat-" + "a1B2c3D4e5F6g7H8i9J0 here.");
            long me = me();
            var mine = scenario;
            scenario = monitored.another(mine);
            found("unclear", ben);
            scenario = mine;
            var review = found("unclear", me);
            var stored = inForce().id();

            var newest = own.newest(workspace, account, start, 1);
            assertThat(newest.hasMore()).isFalse();
            assertThat(newest.checks()).singleElement().satisfies(check -> {
                assertThat(check.id()).isEqualTo(stored);
                assertThat(check.reviewId()).isEqualTo(review.getId());
                assertThat(check.question()).isEqualTo("Does the comment say what to change?");
                assertThat(check.outcome()).isEqualTo(Outcome.NOT_MET);
                assertThat(check.answer()).isEqualTo("Unclear");
                assertThat(check.explanation()).isEqualTo("It does not.");
                assertThat(check.ended()).isNull();
                assertThat(check.practices())
                        .containsExactly(scenario.practice().key());
                assertThat(Objects.requireNonNull(check.work()).itemId())
                        .isEqualTo(scenario.item().getId());
            });
            var opened = own.one(workspace, account, stored).orElseThrow();
            assertThat(opened.check()).isEqualTo(newest.checks().getFirst());
            assertThat(opened.findings())
                    .extracting(Said::statement, Said::explanation)
                    .containsExactly(tuple("The comment does not say what to change.", "The reader has to guess."));
            assertThat(opened.quotes()).containsExactly(new Quote("comment", "1", 1, 1, "Use glpat-*** here."));
            long other = Objects.requireNonNull(data.member(workspace).getId());
            assertThat(own.newest(workspace, other, start, 1).checks()).isEmpty();
            assertThat(own.one(workspace, other, stored)).isEmpty();

            // What is about the person stays theirs, without the work and its words.
            closeToMembers();
            var closed = own.one(workspace, account, stored).orElseThrow();
            assertThat(closed.check().work()).isNull();
            assertThat(closed.workChanged()).isFalse();
            assertThat(closed.quotes()).isEmpty();
            assertThat(closed.findings()).isEqualTo(opened.findings());
            openToMembers();

            // The list gives the answer that took the place, and the old one still opens by its id.
            correct(dispute(stored, "ANSWER"), says("clear"));
            assertThat(own.newest(workspace, account, start, 1).checks())
                    .extracting(OwnCheck::id, OwnCheck::outcome)
                    .containsExactly(tuple(inForce().id(), Outcome.MET));
            assertThat(own.one(workspace, account, stored).orElseThrow().check().ended())
                    .isEqualTo(Ended.CORRECTED);

            scenario = monitored.another(scenario);
            found("unclear", me);
            var first = own.newest(workspace, account, start, 1);
            assertThat(first.hasMore()).isTrue();
            assertThat(first.checks())
                    .extracting(OwnCheck::id)
                    .containsExactly(inForce().id());

            // Another connection opens the work too, and only the one that supplied the words shows them.
            var last = inForce().id();
            monitored.alsoThroughAnother(scenario);
            openToMembers();
            assertThat(own.one(workspace, account, last).orElseThrow().quotes()).isNotEmpty();
            closeThrough(Objects.requireNonNull(scenario.item().getActingConnectionId()));
            var through = own.one(workspace, account, last).orElseThrow();
            assertThat(through.check().work()).isNotNull();
            assertThat(through.quotes()).isEmpty();
        }

        @Test
        void shouldDisputeWhatExplainsEachProblemUntilThePersonTakesItBack(
                @Autowired MonitoredPullRequestData monitored,
                @Autowired CriterionAnswers answered,
                @Autowired ReviewAnswersService answers) {
            scenario = monitored.of(scenario);
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            long me = me();
            found("unclear", me);
            var bare = inForce().id();
            transaction(() -> jdbc.update("DELETE FROM reviews.check_finding WHERE check_id=?", bare));
            scenario = monitored.another(scenario);
            var review = found("unclear", me);
            var explained = inForce().id();
            var written = written(answered.problems(workspace, account, criterion, start));
            Supplier<@Nullable Disagreement> said =
                    () -> Objects.requireNonNull(answered.courses(workspace, account, List.of(written))
                                    .get(written.id()))
                            .disagreement();
            Supplier<List<String>> about = () -> transaction(() -> jdbc.queryForList(
                    "SELECT about FROM reviews.dispute WHERE workspace_id=? ORDER BY created_at,about",
                    String.class,
                    workspace));

            long other = Objects.requireNonNull(data.member(workspace).getId());
            answered.disagree(workspace, other, Set.of(bare, explained), "This is not my work.");
            assertThat(about.get()).isEmpty();

            answered.disagree(workspace, account, Set.of(explained), "It says what to change.");
            assertThat(said.get())
                    .as("the text still rests on the other problem")
                    .isNull();
            answered.disagree(workspace, account, Set.of(bare, explained), null);
            answered.disagree(workspace, account, Set.of(bare, explained), null);
            assertThat(about.get()).containsExactly("CLAIM", "ANSWER");
            assertThat(Objects.requireNonNull(said.get()).reason()).isEqualTo("It says what to change.");

            assertThat(answers.read(workspace, other, review.getId())
                            .findings()
                            .getFirst()
                            .disputes())
                    .singleElement()
                    .satisfies(one -> assertThat(one.reason()).isEqualTo("It says what to change."));

            answered.agree(workspace, account, Set.of(bare, explained));
            assertThat(about.get()).isEmpty();
            assertThat(said.get()).isNull();
        }

        @Test
        void shouldKeepBoardAnswersOutOfPersonalAndWorkspaceCounts(
                @Autowired MonitoredPullRequestData monitored,
                @Autowired CheckSummaries summaries,
                @Autowired OwnChecks own,
                @Autowired WebTestClient http) {
            scenario = monitored.of(scenario);
            openToMembers();
            var review = transaction(() -> data.activeReview(
                    scenario,
                    account,
                    ReviewStatus.RUNNING,
                    start.plus(1, ChronoUnit.HOURS),
                    null,
                    ReviewKind.ITEM,
                    ReviewVersionKind.SUBMITTED_VERSION,
                    ReviewAudience.BOARD));
            admit(review, answer("unclear", me()));
            var member = "mock-jwt-member-" + data.member(workspace).getId();
            for (String page : List.of("/comparison", "/answers"))
                get(http, member, reviews() + review.getId() + page)
                        .expectStatus()
                        .isNotFound();
            var owner = ReviewIntegrationData.memberToken(scenario);
            long criterion = workflow.criterion("comment-clarity").id();
            assertThat(answers(http, owner, criterion, "?work=MINE").content()).isEmpty();
            assertThat(findings(http, owner, "?work=MINE").content()).isEmpty();
            assertThat(answers(http, member, criterion, "?work=EVERYONE").content())
                    .isEmpty();
            assertThat(findings(http, member, "?work=EVERYONE").content()).isEmpty();
            var scopes = List.of(new Scope(true, null), new Scope(false, null));
            for (var scope : scopes)
                assertThat(summaries.read(workspace, account, scope, start)).isEmpty();
            assertThat(own.newest(workspace, account, start, 1).checks()).isEmpty();

            // The same person and the same readable work count when the review is personal.
            transaction(() -> jdbc.update(
                    "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                    workspace,
                    review.getId()));
            var personal = transaction(() -> review(2));
            admit(personal, answer("clear", me()));
            var comparison = read(http, member, personal.getId() + "/comparison", ReviewComparisonDTO.class);
            assertThat(comparison.workflows())
                    .singleElement()
                    .satisfies(workflow -> assertThat(workflow.previous()).isNull());
            for (var scope : scopes)
                assertThat(summaries.read(workspace, account, scope, start)).hasSize(1);
        }

        @Test
        void shouldCountAPieceOfWorkOnceByTheAnswersThatStandNow(
                @Autowired MonitoredPullRequestData monitored, @Autowired CheckSummaries summaries) {
            scenario = monitored.of(scenario);
            openToMembers();
            long me = me();
            Supplier<List<Summary>> mine = () -> summaries.read(workspace, account, new Scope(true, null), start);

            // Five comments, of which one is unclear.
            var places = LongStream.rangeClosed(1, 5)
                    .mapToObj(number -> new Place("comment", Long.toString(number)))
                    .toList();
            for (var place : places) text.put(place, "Comment " + place.partKey());
            var said = places.stream()
                    .map(place ->
                            answer(place, place.equals(FIRST) ? "unclear" : "clear", List.of(quote(place, ada)), me))
                    .toList();
            var criterion = workflow.criterion("comment-clarity");
            admit(
                    transaction(() -> review(1)),
                    new RunAnswers(
                            List.of(new Coverage(criterion.id(), criterion.versionId(), true, places, List.of())),
                            said.stream().flatMap(one -> one.answers().stream()).toList(),
                            said.getFirst().claims(),
                            said.getFirst().digests()));
            assertThat(mine.get()).containsExactly(summary(0, 1, 0, null));

            // A person decides the unclear one, and the next read follows.
            var unclear = stored().stream()
                    .filter(one -> "unclear".equals(one.option()))
                    .findFirst()
                    .orElseThrow();
            correct(dispute(unclear.id(), "ANSWER"), says("clear"));
            assertThat(mine.get()).containsExactly(summary(1, 0, 0, null));

            // The next version of other work replaces the version before it.
            scenario = monitored.another(scenario);
            found("unclear", me);
            assertThat(mine.get()).containsExactly(summary(1, 0, 1, null));
            admit(transaction(() -> review(2)), answer("clear", me));
            assertThat(mine.get()).containsExactly(summary(2, 0, 0, null));
            assertThat(summaries.read(
                            workspace,
                            account,
                            new Scope(true, null),
                            Instant.now().plusSeconds(1)))
                    .isEmpty();
        }

        @Test
        void shouldCountAPieceOfWorkOnceForAQuestionWithAPracticeAndACompetency(
                @Autowired MonitoredPullRequestData monitored, @Autowired CheckSummaries summaries) {
            scenario = monitored.of(scenario);
            openToMembers();
            var slug = scenario.practice().key();
            long skill = published.competency(workspace, "a-skill");
            workflow = published.publish(
                    workspace,
                    "review-comments",
                    2,
                    CRITERIA.replace("\"learning\":[\"the-practice\"]", "\"learning\":[\"the-practice\",\"a-skill\"]")
                            .replace("the-practice", slug));
            found("clear", me());

            assertThat(summaries.read(workspace, account, new Scope(true, null), start))
                    .singleElement()
                    .satisfies(one -> {
                        assertThat(one.met()).isEqualTo(1);
                        assertThat(one.question().basedOn()).containsExactly(practice);
                        assertThat(one.question().relevantTo()).containsExactlyInAnyOrder(practice, skill);
                    });
        }

        @Test
        void shouldGiveTheSameStatusWhateverTimeTheCountsCover(
                @Autowired MonitoredPullRequestData monitored, @Autowired CheckSummaries summaries) {
            scenario = monitored.of(scenario);
            openToMembers();
            long me = me();
            // One comment of the work is old, and a later one is not.
            answered = start.minus(100, ChronoUnit.DAYS);
            var old = answer("unclear", me);
            answered = start;
            var later = answer(SECOND, "clear", List.of(quote(SECOND, ada)), me);
            var criterion = workflow.criterion("comment-clarity");
            admit(
                    transaction(() -> review(1)),
                    new RunAnswers(
                            List.of(new Coverage(
                                    criterion.id(), criterion.versionId(), true, List.of(FIRST, SECOND), List.of())),
                            Stream.concat(old.answers().stream(), later.answers().stream())
                                    .toList(),
                            old.claims(),
                            old.digests()));
            for (var option : List.of("clear", "unclear", "unclear")) {
                scenario = monitored.another(scenario);
                found(option, me);
            }

            IntFunction<Summary> since = days -> summaries
                    .read(
                            workspace,
                            account,
                            new Scope(true, null),
                            Instant.now().minus(days, ChronoUnit.DAYS))
                    .getFirst();
            assertThat(since.apply(90)).isEqualTo(new Summary(question(), 2, 0, 2, 0, 0, null, Status.MIXED, null));
            // The old comment makes the piece a part of what is met, and only in the counts.
            assertThat(since.apply(180)).isEqualTo(new Summary(question(), 1, 1, 2, 0, 0, null, Status.MIXED, null));
        }

        @Test
        void shouldSummarizeForAWorkspaceAndARepositoryOnlyTheWorkThatTheReaderCanOpen(
                @Autowired MonitoredPullRequestData monitored, @Autowired CheckSummaries summaries) {
            scenario = monitored.of(scenario);
            found("clear", ben);
            scenario = monitored.elsewhere(scenario);
            openToMembers();
            found("unclear", ada);
            long repository = transaction(() -> Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT parent_item_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                    Long.class,
                    workspace,
                    scenario.item().getId())));
            // Of this piece in the second repository a review left out the only comment.
            scenario = monitored.another(scenario);
            var criterion = workflow.criterion("comment-clarity");
            admit(
                    transaction(() -> review(1)),
                    new RunAnswers(
                            List.of(new Coverage(
                                    criterion.id(),
                                    criterion.versionId(),
                                    false,
                                    List.of(FIRST),
                                    List.of(new Left(FIRST, Gap.TOO_LARGE)))),
                            List.of(),
                            List.of(),
                            Map.of()));

            long reader = Objects.requireNonNull(data.member(workspace).getId());
            Supplier<List<Summary>> all = () -> summaries.read(workspace, reader, new Scope(false, null), start);
            assertThat(all.get()).containsExactly(summary(1, 0, 1, 1));
            assertThat(summaries.read(workspace, reader, new Scope(false, repository), start))
                    .containsExactly(summary(0, 0, 1, 1));
            assertThat(summaries.read(workspace, reader, new Scope(true, null), start))
                    .as("the work of other people is not the reader's own")
                    .isEmpty();

            closeToMembers();
            assertThat(all.get()).isEmpty();
        }
    }

    @Test
    void shouldTellAnAdminWhatNamesAPracticeAndRefuseToDeleteIt(@Autowired WebTestClient http) {
        published.practice(workspace, "nobody-names-it", "Alone.");
        var admin = ReviewIntegrationData.memberToken(scenario);
        var entries = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/learning/entries";
        var names = "$[?(@.key=='%s')].namedBy[*]";
        var slug = scenario.practice().key();
        admit(review(1), answer("unclear", ada));
        get(http, admin, entries)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(names.formatted(slug))
                .isEqualTo(List.of("CRITERION", "FINDING"))
                .jsonPath(names.formatted("nobody-names-it"))
                .isEmpty();
        send(http, HttpMethod.DELETE, admin, entries + "/" + slug + "?expectedRevision=0", "")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.LEARNING_ENTRY_IN_USE.uri().toString());
    }

    private Question question() {
        return new Question(
                workflow.criterion("comment-clarity").id(),
                "Does the comment say what to change?",
                List.of(practice),
                Set.of(practice),
                true);
    }

    private Summary summary(int met, int partly, int not, @Nullable Integer notChecked) {
        var status = notChecked == null ? Status.NOT_ENOUGH_YET : null;
        return new Summary(question(), met, partly, not, 0, 0, notChecked, status, null);
    }

    private void closeToMembers() {
        jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,public_observation_at=NULL
                WHERE workspace_id=?
                """, workspace);
    }

    private void closeThrough(long connection) {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,
                    public_observation_at=NULL WHERE workspace_id=? AND connection_id=?
                """, workspace, connection)).isOne();
    }

    private void openToMembers() {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(),%s WHERE workspace_id=?
                """.formatted(WITH_CURRENT_ACCESS), workspace)).isPositive();
    }

    private String reviews() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/";
    }

    private <T> T read(WebTestClient http, String token, String path, Class<T> type) {
        return Objects.requireNonNull(get(http, token, reviews() + path)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private static WebTestClient.ResponseSpec get(WebTestClient http, String token, String path) {
        return http.get().uri(path).headers(h -> h.setBearerAuth(token)).exchange();
    }

    private static WebTestClient.ResponseSpec send(
            WebTestClient http, HttpMethod method, String token, String path, String body) {
        return http.method(method)
                .uri(path)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    /** A Finding of the Workflow that explains no answer, as a run reports it beside its questions. */
    private UUID finding() {
        var id = UUID.randomUUID();
        transaction(() -> {
            var run = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,queued_at,
                        last_position)
                    SELECT ?,review_id,?,'{"workflow":"review-comments"}','[]',now(),0 FROM reviews.review_check
                    WHERE item_id=? LIMIT 1
                    """, workspace, run, scenario.item().getId());
            jdbc.update(
                    "INSERT INTO reviews.finding(id,workspace_id,item_id,kind) VALUES (?,?,?,'POSITIVE')",
                    id,
                    workspace,
                    scenario.item().getId());
            jdbc.update("""
                    INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,run_id,item_version,state,
                        statement,explanation)
                    VALUES (?,?,?,'POSITIVE',1,?,'v1','ACTIVE','Good.','Others can build on it.')
                    """, id, workspace, id, run);
            return jdbc.update("""
                    INSERT INTO reviews.evidence(id,workspace_id,finding_version_id,ordinal,kind,item_id,version)
                    VALUES (gen_random_uuid(),?,?,0,'LOCATION',?,'v1')
                    """, workspace, id, scenario.item().getId());
        });
        return id;
    }

    private void duplicate(UUID finding, UUID of) {
        transaction(() -> {
            versions.duplicate(workspace, finding, of);
            return true;
        });
    }

    private List<UUID> told() {
        return transaction(() -> versions.findings(workspace, scenario.item().getId(), "review-comments")).stream()
                .map(one -> UUID.fromString(one.told().path("id").asString()))
                .toList();
    }
}
