package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.ai.usage.UsageDataCatalog;
import de.tum.cit.aet.hephaestus.context.entities.items.item.SourceItemsAdapter;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter.OutlineDocumentImportsAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.adapter.SlackThreadImports;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PersonBindings;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.InPlaceActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems.Match;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.ReviewPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.runs.adapter.ReviewPersonalSources;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class UsageDataCatalogDatabaseTest {
    private static SourceItems sources(NamedParameterJdbcTemplate jdbc) {
        var client = JdbcClient.create(jdbc);
        var places = new InPlaceActorPlaces(jdbc.getJdbcOperations());
        return new SourceItemsAdapter(
                client, new OutlineDocumentImportsAdapter(client), new SlackThreadImports(client, places), places);
    }

    /** The request in the history fixture has work below it that is no longer selected. Select it through the same connection. */
    private static List<Long> reviewedSources(NamedParameterJdbcTemplate jdbc) {
        // The fixtures take a plain DriverManagerDataSource for the connection of a schema owner and skip it.
        var source = new DelegatingDataSource(
                Objects.requireNonNull(jdbc.getJdbcTemplate().getDataSource()));
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx -> {
            var below = WorkFixtures.supply(992101, 992700, new ItemKind(ItemKind.GITHUB_ISSUE), "119", 4L);
            assertThat(below.itemId()).isEqualTo(5L);
        });
        return List.of(992109L);
    }

    @Test
    void shouldMatchWorkspaceItemsAndTheirImmediateSelectedChildrenOnly() throws Exception {
        var database = PracticeDatabase.withHistory("prod");
        // The fixtures leave out a bare driver source, because an owner statement uses one.
        var dataSource = new DelegatingDataSource(PracticeDatabase.dataSource(database));
        var jdbc = new NamedParameterJdbcTemplate(dataSource);
        var sources = sources(jdbc);
        var reviews = new ReviewPersonalSources(jdbc, sources, new InPlaceActorPlaces(jdbc.getJdbcOperations()));
        var reviewed = reviewedSources(jdbc);
        assertThat(reviews.reviewIds(null, reviewed, List.of(), List.of()))
                .containsExactlyInAnyOrderElementsOf(reviewIds(111, 112, 113, 601, 602, 603, 604, 605, 606, 621));
        assertThat(reviews.reviewIds(null, List.of(4L, 5L), List.of(), List.of()))
                .as("workspace item IDs cannot identify provider rows")
                .isEmpty();
        assertThat(reviews.reviewIds(null, List.of(), reviewed, reviewed)).isEmpty();

        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(tx -> {
            var issue = new ItemKind(ItemKind.GITHUB_ISSUE);
            var repository = new StoredWorkFixtures.Place(
                    true, 992108, 992102, 108, "cutover/project", "https://practice-v1.example/cutover/project");
            var first = StoredWorkFixtures.work(jdbc.getJdbcTemplate(), repository, false, 2, "Parent", null);
            var second = StoredWorkFixtures.work(jdbc.getJdbcTemplate(), repository, false, 3, "Child", null);
            var parent = first.select(992101, 992700);
            var child = StoredWorkFixtures.selectWork(992101, parent.itemId(), second.id());
            var grandchild = WorkFixtures.supply(992101, 992700, issue, "993702", child.itemId());
            var direct = new Match(992101, parent.itemId(), true);
            assertThat(sources.find(List.of(first.id()), List.of(), List.of()))
                    .containsExactlyInAnyOrder(direct, new Match(992101, child.itemId(), false));
            assertThat(sources.find(List.of(first.id(), second.id()), List.of(), List.of()))
                    .containsExactlyInAnyOrder(
                            direct,
                            new Match(992101, child.itemId(), true),
                            new Match(992101, grandchild.itemId(), false));
            assertThat(WorkFixtures.withdraw(992101, 992700, child.itemId())).isTrue();
            assertThat(sources.find(List.of(first.id()), List.of(), List.of())).containsExactly(direct);
            assertThat(sources.find(List.of(second.id()), List.of(), List.of()))
                    .containsExactly(new Match(992101, child.itemId(), true));
        });
    }

    @Test
    void shouldExportAndEraseProductRows() throws Exception {
        var database = PracticeDatabase.withHistory("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var mapper = JsonMapper.builder().findAndAddModules().build();
        var person = new PersonScope(992106L, List.of(), List.of(992103L));

        var products = products(jdbc, mapper);
        var runtime = new UsageDataCatalog(
                jdbc,
                mapper,
                new ReviewPersonalSources(jdbc, sources(jdbc), new InPlaceActorPlaces(jdbc.getJdbcOperations())),
                new InPlaceActorPlaces(jdbc.getJdbcOperations()));
        var stores = new ArrayList<PersonDataContributor>(runtime.contributors());
        stores.addAll(products.contributors());
        stores.addAll(new ReviewPersonDataCatalog(jdbc, mapper, new InPlaceActorPlaces(jdbc.getJdbcOperations()))
                .contributors());
        var frozen = stores.stream()
                .map(store -> new Selected(store, store.select(person)))
                .toList();
        frozen.forEach(entry -> PersonDataBundles.records(entry.store(), entry.selection(), person));
        frozen.forEach(entry -> entry.store().prepareErasure(entry.selection(), person));
        var transactions = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(plain.getDataSource())));
        transactions.executeWithoutResult(transaction -> frozen.stream()
                .sorted(Comparator.comparingInt(
                        entry -> TestDataOwner.position(entry.store().store())))
                .forEach(entry -> entry.store().erase(entry.selection(), person)));
        assertThat(plain.queryForList(
                        "SELECT id FROM review_check WHERE id=?",
                        UUID.class,
                        UUID.fromString("00000000-0000-0000-0000-000000992141")))
                .isEmpty();
    }

    /**
     * A mentor attempt's call names the review it answers, so a person's erasure selects it through that review, as it
     * selects the review's own job calls, and detaches it: a new source id and no review, with its cost kept.
     */
    @Test
    void shouldSelectAndDetachAMentorAttemptsCallsThroughTheReviewItAnswers() throws Exception {
        var database = PracticeDatabase.withHistory("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var catalog = catalog(jdbc, sources(jdbc));
        var job = UUID.fromString("00000000-0000-0000-0000-000000992111");
        // In migrated history the review has the ID of the job that produced its results.
        UUID review = job;
        long workspace = 992101;
        UUID attempt = UUID.randomUUID();
        UUID call = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,funding_source,initial_pricing_state,pricing_state,call_state,settle_after,cost_bound_usd,
                occurred_at,started_at)
            VALUES (?,?,'MENTOR_ATTEMPT','MENTOR_ATTEMPT',?,2,?,'CHAT','WORKSPACE','UNPRICED','UNPRICED','OPEN',
                clock_timestamp()+interval '5 minutes',0.25,clock_timestamp(),clock_timestamp())
            """, call, workspace, attempt, review);
        UUID step = UUID.randomUUID();
        UUID stepCall = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,practice_id,review_step_id,pricing_state,cost_usd,occurred_at,started_at)
            VALUES (?,?,'PRACTICE_REVIEW','REVIEW_JOB',?,0,?,'CHAT',11,?,'PRICED',0.10,now(),now())
            """, stepCall, workspace, job, review, step);
        var person = new PersonScope(992106L, List.of(), List.of(992103L));
        var ledger = catalog.contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();

        var selection = ledger.select(person);
        assertThat(selection.rows())
                .anySatisfy(row -> assertThat(row.columns()).containsEntry("source_id", attempt.toString()));
        assertThat(PersonDataBundles.records(ledger, selection, person)).anySatisfy(source -> {
            assertThat(source.path("source_id").asString()).isEqualTo(job.toString());
            assertThat(source.path("calls")).anySatisfy(receipt -> {
                assertThat(receipt.path("review_step_id").asString()).isEqualTo(step.toString());
                assertThat(receipt.path("practice_id").asLong()).isEqualTo(11);
            });
        });
        ledger.erase(selection, person);
        assertThat(plain.queryForMap(
                        "SELECT review_step_id, review_id, cost_usd FROM llm_usage_event WHERE id=?", stepCall))
                .containsEntry("review_step_id", null)
                .containsEntry("review_id", null)
                .hasEntrySatisfying(
                        "cost_usd", cost -> assertThat((BigDecimal) cost).isEqualByComparingTo("0.10"));

        assertThat(plain.queryForObject("SELECT source_id FROM llm_usage_event WHERE id=?", UUID.class, call))
                .isNotEqualTo(attempt);
        assertThat(plain.queryForList("SELECT review_id FROM llm_usage_event WHERE id=?", UUID.class, call))
                .containsExactly((UUID) null);
        assertThat(plain.queryForObject(
                        "SELECT cost_bound_usd FROM llm_usage_event WHERE id=?", BigDecimal.class, call))
                .isEqualByComparingTo("0.25");
    }

    /** A review of the current engine has no job: its calls name the run as their source and the review itself. */
    @Test
    void shouldSelectAndDetachTheCallsOfAReviewWithoutAJobAndSettleTheOpenOne() throws Exception {
        var database = PracticeDatabase.withHistory("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var review = UUID.fromString("00000000-0000-0000-0000-000000992113");
        var otherReview = UUID.fromString("00000000-0000-0000-0000-000000992112");
        plain.update("UPDATE review SET requested_by_id=992106 WHERE id=?", review);
        UUID run = UUID.randomUUID();
        UUID ended = UUID.randomUUID();
        UUID open = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,runtime_call,call_state,pricing_state,cost_usd,cost_bound_usd,occurred_at,started_at)
            VALUES (?,992101,'RUNTIME_REVIEW','REVIEW_JOB',?,1,?,'CHAT','first','ENDED','PRICED',0.10,0.30,now(),now()),
                   (?,992101,'RUNTIME_REVIEW','REVIEW_JOB',?,1,?,'CHAT','second','OPEN','PRICED',0,0.25,now(),now()),
                   (?,992101,'RUNTIME_REVIEW','REVIEW_JOB',?,1,?,'CHAT','first','OPEN','PRICED',0,0.25,now(),now())
            """, ended, run, review, open, run, review, other, UUID.randomUUID(), otherReview);
        var person = new PersonScope(992106L, List.of(), List.of());
        var ledger = catalog(jdbc, sources(jdbc)).contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();

        var selection = ledger.select(person);
        assertThat(selection.rows())
                .contains(
                        new PersonDataSelection.RowKey(Map.of("source_id", run.toString(), "workspace_id", "992101")));
        assertThat(PersonDataBundles.records(ledger, selection, person)).anySatisfy(source -> {
            assertThat(source.path("source_id").asString()).isEqualTo(run.toString());
            assertThat(source.path("calls")
                            .valueStream()
                            .map(sent -> sent.path("id").asString()))
                    .containsExactlyInAnyOrder(ended.toString(), open.toString());
        });
        ledger.erase(selection, person);

        assertThat(plain.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE source_id=? OR review_id=?",
                        Long.class,
                        run,
                        review))
                .isZero();
        assertThat(plain.queryForMap("SELECT call_state,cost_usd FROM llm_usage_event WHERE id=?", ended))
                .containsEntry("call_state", "ENDED")
                .hasEntrySatisfying(
                        "cost_usd", cost -> assertThat((BigDecimal) cost).isEqualByComparingTo("0.10"));
        assertThat(plain.queryForMap(
                        "SELECT call_state,pricing_state,cost_usd,cost_bound_usd FROM llm_usage_event WHERE id=?",
                        open))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null)
                .hasEntrySatisfying(
                        "cost_bound_usd", cost -> assertThat((BigDecimal) cost).isEqualByComparingTo("0.25"));
        assertThat(plain.queryForMap("SELECT call_state,review_id FROM llm_usage_event WHERE id=?", other))
                .containsEntry("call_state", "OPEN")
                .containsEntry("review_id", otherReview);
    }

    private static UsageDataCatalog catalog(NamedParameterJdbcTemplate jdbc, SourceItems sources) {
        var mapper = JsonMapper.builder().findAndAddModules().build();
        return new UsageDataCatalog(
                jdbc,
                mapper,
                new ReviewPersonalSources(jdbc, sources, new InPlaceActorPlaces(jdbc.getJdbcOperations())),
                new InPlaceActorPlaces(jdbc.getJdbcOperations()));
    }

    private static List<UUID> reviewIds(Integer... numbers) {
        return List.of(numbers).stream()
                .map(number -> UUID.fromString("00000000-0000-0000-0000-000000992" + number))
                .toList();
    }

    private static PracticesPersonDataCatalog products(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        var deliveries = mock(SlackDeliveries.class);
        when(deliveries.forAccount(992106L)).thenReturn(new SlackDeliveries.Status(false, List.of()));
        return new PracticesPersonDataCatalog(
                jdbc,
                mapper,
                new PersonBindings(
                        mock(PersonIdentityResolver.class),
                        mock(AccountMembershipWorkspaces.class),
                        sources(jdbc),
                        mock(BoardReviewRequesters.class),
                        mock(RecordedScmWork.class)),
                mock(ErasedCheckLocks.class),
                deliveries,
                new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                mock(ConversationContextLocks.class),
                mock(OwnerScope.class),
                new InPlaceActorPlaces(jdbc.getJdbcOperations()));
    }

    private record Selected(PersonDataContributor store, PersonDataSelection selection) {}
}
