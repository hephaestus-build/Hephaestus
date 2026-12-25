package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class ResultMarkServiceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Autowired
    ResultMarkService service;

    @Autowired
    ResultRepository results;

    @Autowired
    ResultMarkRepository marks;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private Results holds;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ResultStore store;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void incorrectMarkAndRemovalDoNotChangeCurrentOccupancy() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var mark = service.create(
                result.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.INCORRECT,
                scenarioAccountId,
                "Incorrect location");
        assertThat(results.findCurrentClaim(
                        result.getWorkspaceId(),
                        result.getPracticeId(),
                        result.getItemId(),
                        result.getDeveloperId(),
                        null))
                .get()
                .extracting(Result::getId)
                .isEqualTo(result.getId());
        var removed = service.remove(
                result.getWorkspaceId(), result.getId(), mark.getId(), scenarioAccountId, "The location is verified");
        assertThat(removed.getRemovedAt()).isNotNull();
        assertThat(results.findById(result.getId()).orElseThrow().getEndedAt()).isNull();
    }

    @Test
    void shouldCountAMarkAndItsRemoval() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        double set = marked("set");
        double removed = marked("removed");
        var mark = service.create(
                result.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.INCORRECT,
                scenarioAccountId,
                "Incorrect location");

        service.remove(
                result.getWorkspaceId(), result.getId(), mark.getId(), scenarioAccountId, "The location is verified");

        assertThat(marked("set")).isEqualTo(set + 1);
        assertThat(marked("removed")).isEqualTo(removed + 1);
    }

    private double marked(String change) {
        return meters.get(PracticeMetrics.RESULT_MARKED)
                .tags("kind", "incorrect", "change", change)
                .counter()
                .count();
    }

    @Test
    void repeatedRemovalKeepsTheFirstActorReasonAndTime() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var mark = service.create(
                result.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.ACCEPTED,
                scenarioAccountId,
                "Intentional tradeoff");
        var first = service.remove(
                result.getWorkspaceId(), result.getId(), mark.getId(), scenarioAccountId, "Reconsidered");
        var firstStored = marks.findById(first.getId()).orElseThrow();
        var second = service.remove(
                result.getWorkspaceId(), result.getId(), mark.getId(), scenarioAccountId, "Second request");
        assertThat(second.getRemovedAt()).isEqualTo(firstStored.getRemovedAt());
        assertThat(second.getRemovalReason()).isEqualTo("Reconsidered");
        assertThat(second.getRemovedById()).isEqualTo(first.getRemovedById());
    }

    @Test
    void foreignResultCannotBeMarked() {
        var result = data.result(data.scenario(), ResultOutcome.MET, Instant.now());
        assertThatThrownBy(() -> service.create(
                        scenario.workspace().getId(),
                        result.getId(),
                        ResultMarkKind.INCORRECT,
                        scenarioAccountId,
                        "Wrong workspace"))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void activeDuplicateMarkIsAConflict() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        service.create(
                result.getWorkspaceId(), result.getId(), ResultMarkKind.ACCEPTED, scenarioAccountId, "Intentional");
        assertThatThrownBy(() -> service.create(
                        result.getWorkspaceId(), result.getId(), ResultMarkKind.ACCEPTED, scenarioAccountId, "Again"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(
                                ((ResponseStatusException) e).getStatusCode().value())
                        .isEqualTo(409));
    }

    @Test
    void shouldAnswerEachHoldForItsOwnTime() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var foreign = data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        long ws = result.getWorkspaceId();
        assertThat(hold(result)).isEqualTo(new Results.Held.Stands());

        var mark = markIncorrect(result);
        assertThat(hold(result)).isEqualTo(new Results.Held.MarkedIncorrect());
        assertThat(hold(result)).isEqualTo(new Results.Held.MarkedIncorrect());
        service.remove(ws, result.getId(), mark.getId(), scenarioAccountId, "The location is verified");
        assertThat(hold(result)).isEqualTo(new Results.Held.Stands());

        store.endCurrent(ws, result.getItemId(), ResultEndReason.WORK_CHANGED, Instant.now());
        assertThat(hold(result)).isEqualTo(new Results.Held.Ended(ResultEndReason.WORK_CHANGED));

        var unknown = UUID.randomUUID();
        assertThat(transactions.<Map<UUID, Results.Held>>execute(
                        status -> holds.hold(ws, List.of(foreign.getId(), unknown))))
                .isEqualTo(Map.of(foreign.getId(), new Results.Held.Deleted(), unknown, new Results.Held.Deleted()));
    }

    /** Whichever of the two is second waits, and the answer names each mark and each removal that is committed by then. */
    @Test
    void shouldOrderAHoldWithAMarkAndWithItsRemoval() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var holding = Tx.stopping(() -> hold(result), "markedIncorrect");

        var heldFirst = meetings.meet(holding, Tx.running(() -> markIncorrect(result)));
        assertThat(heldFirst.secondWaited()).isTrue();
        assertThat(heldFirst.first()).isEqualTo(new Results.Held.Stands());

        var removedFirst = meetings.meet(
                Tx.stopping(() -> removeMark(result, heldFirst.second()), "update result_mark"),
                Tx.running(() -> hold(result)));
        assertThat(removedFirst.secondWaited()).isTrue();
        assertThat(removedFirst.second()).isEqualTo(new Results.Held.Stands());

        var markedFirst = meetings.meet(
                Tx.stopping(() -> markIncorrect(result), "insert into result_mark"), Tx.running(() -> hold(result)));
        assertThat(markedFirst.secondWaited()).isTrue();
        assertThat(markedFirst.second()).isEqualTo(new Results.Held.MarkedIncorrect());

        var heldBeforeRemoval = meetings.meet(holding, Tx.running(() -> removeMark(result, markedFirst.first())));
        assertThat(heldBeforeRemoval.secondWaited()).isTrue();
        assertThat(heldBeforeRemoval.first()).isEqualTo(new Results.Held.MarkedIncorrect());
        assertThat(hold(result)).isEqualTo(new Results.Held.Stands());
    }

    /** A migrated result that keeps its text stands. A marked one keeps its mark when its text is cleared. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNameTheFirstReasonOfAnEmptiedResult(boolean recordedSources) {
        var result = migrated(recordedSources);
        assertThat(hold(result)).isEqualTo(new Results.Held.Stands());

        var mark = markIncorrect(result);
        clearText(result);
        store.endCurrent(result.getWorkspaceId(), result.getItemId(), ResultEndReason.WORK_CHANGED, Instant.now());

        assertThat(hold(result)).isEqualTo(new Results.Held.MarkedIncorrect());
        removeMark(result, mark);
        assertThat(hold(result)).isEqualTo(new Results.Held.Emptied());
    }

    @Test
    void shouldOrderAHoldWithTheClearingOfTheText() {
        var clearedFirst = migrated(true);
        var after = meetings.meet(
                Tx.stopping(() -> clearText(clearedFirst), "explanation=NULL,example=NULL"),
                Tx.running(() -> hold(clearedFirst)));
        assertThat(after.secondWaited()).isTrue();
        assertThat(after.second()).isEqualTo(new Results.Held.Emptied());

        scenario = data.onOtherWork(scenario);
        var heldFirst = migrated(true);
        var before = meetings.meet(
                Tx.stopping(() -> hold(heldFirst), "markedIncorrect"), Tx.running(() -> clearText(heldFirst)));
        assertThat(before.secondWaited()).isTrue();
        assertThat(before.first()).isEqualTo(new Results.Held.Stands());
        assertThat(hold(heldFirst)).isEqualTo(new Results.Held.Emptied());
    }

    /** A result as the 1.0 upgrade left it. The upgrade could not record the source kinds of each one. */
    private Result migrated(boolean recordedSources) {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE result SET evidence_version=0,source_kinds=CASE WHEN ? THEN source_kinds END WHERE id=?",
                    recordedSources,
                    result.getId());
        });
        return result;
    }

    /** Clears the text as the erasure of another member of the workspace does. */
    private long clearText(Result result) {
        var member = new PersonScope(data.member(result.getWorkspaceId()).getId(), List.of(), List.of());
        var texts = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(store -> store.store().equals("migrated_result_text"))
                .findFirst()
                .orElseThrow();
        return Objects.requireNonNull(transactions.<Long>execute(status -> texts.erase(texts.select(member), member)));
    }

    private Results.Held hold(Result result) {
        var held = transactions.<Map<UUID, Results.Held>>execute(
                status -> holds.hold(result.getWorkspaceId(), List.of(result.getId())));
        return Objects.requireNonNull(Objects.requireNonNull(held).get(result.getId()));
    }

    private ResultMark markIncorrect(Result result) {
        return service.create(
                result.getWorkspaceId(),
                result.getId(),
                ResultMarkKind.INCORRECT,
                scenarioAccountId,
                "Incorrect location");
    }

    private ResultMark removeMark(Result result, ResultMark mark) {
        return service.remove(
                result.getWorkspaceId(), result.getId(), mark.getId(), scenarioAccountId, "The location is verified");
    }
}
