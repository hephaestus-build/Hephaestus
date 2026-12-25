package de.tum.cit.aet.hephaestus.mentor.plan;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.MentoringPlanPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanDTO.PlanPersonDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanRequests.CreateMentoringPlanRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanRequests.SaveMentoringPlanDraftRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanRequests.SetMentoringPlanAudienceRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanRequests.SetMentoringPlanContactRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanRequests.SetMentoringPlanStatusRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.OwnMentoringPlanDTO.OwnDateDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.PlanDocument.Milestone;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What admins do with a Mentoring Plan, and what its people see of it (ADR 0196). */
class MentoringPlanRoutesIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final PlanDocument PLAN = Plans.plan();
    private static final PlanDocument OTHER = named("Second release");

    /** Where each message, task or event for a person starts. */
    private static final List<String> WAYS_OUT = List.of(
            "agent_action",
            "conversation_entry",
            "event_publication",
            "mentor_effect",
            "mentor_event",
            "mentor_message",
            "mentor_request");

    @Autowired
    private WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MentoringPlans plans;

    @Autowired
    private MentoringPlanPersonDataCatalog personStore;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PeopleRegistry registry;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper json;

    /** Reads past row-level security, which hides the rows of a plan from an unbound role. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private record Request(
            HttpMethod method, String path, @Nullable Object body) {}

    private Workspace course;
    private long workspace;
    private long admin;
    private long ada;
    private long bo;
    private long cy;

    @BeforeEach
    void setUp() {
        course = workspace("course");
        workspace = Objects.requireNonNull(course.getId());
        admin = member(course, "Ina Instructor", WorkspaceRole.ADMIN);
        ada = member(course, "Ada Lovelace", WorkspaceRole.MEMBER);
        bo = member(course, "Bo Hidden", WorkspaceRole.MEMBER);
        cy = member(course, "Cy Curious", WorkspaceRole.MEMBER);
    }

    @Test
    void shouldKeepADraftWithProblemsAndPublishItOnlyWithoutThem() {
        var unfinished = json.readValue("{\"name\":\"First release\"}", PlanDocument.class);
        var plan = create(unfinished);

        assertThat(plan.status()).isEqualTo(MentoringPlanStatus.DRAFT);
        assertThat(plan.draft()).isEqualTo(unfinished);
        assertThat(plan.problems()).isNotEmpty();
        assertThat(preview(plan).problems()).isEqualTo(plan.problems());
        assertThat(preview(plan).timelines()).isEmpty();
        publish(plan).expectStatus().isBadRequest().expectBody(Void.class);

        var saved = ok(save(plan, PLAN));
        assertThat(saved.problems()).isEmpty();
        assertThat(preview(saved).revision()).isEqualTo(saved.revision());
        assertThat(preview(saved).timelines()).hasSameSizeAs(PlanPreview.of(PLAN));
        assertThat(own(ada)).as("nobody but admins knows of a draft").isEmpty();

        var published = ok(publish(saved));
        assertThat(published.status()).isEqualTo(MentoringPlanStatus.PUBLISHED);
        assertThat(published.publishedVersion()).isEqualTo(1);
        assertThat(published.publishedBy()).isEqualTo(person(admin, "Ina Instructor"));
        assertThat(published.unpublishedChanges()).isFalse();
        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(seen.plan()).isEqualTo(PLAN));

        // The names of both kinds of moment, as the generated clients send and read them.
        var moments = List.of(
                Map.of("type", "AROUND_MILESTONE", "key", "before-merged"), Map.of("type", "WEEKLY", "key", "monday"));
        ask(
                        HttpMethod.PUT,
                        admin,
                        at(published, "/draft"),
                        Map.of("revision", published.revision(), "draft", Map.of("moments", moments)))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ask(HttpMethod.GET, admin, at(published, ""), null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.draft.moments[*].type")
                .isEqualTo(List.of("AROUND_MILESTONE", "WEEKLY"));
    }

    @Test
    void shouldKeepWhatPeopleSeeUntilTheNextPublishAndNeverChangeAnOldVersion() {
        var published = published();
        var first = version(published, 1);

        var edited = ok(save(published, OTHER));

        assertThat(edited.unpublishedChanges()).isTrue();
        assertThat(own(ada)).extracting(OwnMentoringPlanDTO::plan).containsExactly(PLAN);

        var again = ok(publish(edited));

        assertThat(again.publishedVersion()).isEqualTo(2);
        assertThat(own(ada)).extracting(OwnMentoringPlanDTO::plan).containsExactly(OTHER);
        assertThat(version(again, 1)).isEqualTo(first);
        assertThat(first.plan()).isEqualTo(PLAN);
        assertThat(versions(again))
                .extracting(MentoringPlanVersionSummaryDTO::number)
                .containsExactly(2, 1);
        ask(HttpMethod.GET, admin, at(again, "/versions/3"), null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldHideAWithdrawnPlanAndShowTheSameVersionAgain() {
        var published = published();

        var withdrawn = ok(status(published, MentoringPlanStatus.WITHDRAWN));

        assertThat(withdrawn.status()).isEqualTo(MentoringPlanStatus.WITHDRAWN);
        assertThat(withdrawn.publishedVersion()).isNull();
        assertThat(own(ada)).isEmpty();
        assertThat(refusal(ask(HttpMethod.GET, ada, "/mentoring-plans/" + published.id(), null)))
                .isEqualTo(refusal(ask(HttpMethod.GET, ada, "/mentoring-plans/" + UUID.randomUUID(), null)));

        var again = ok(publish(withdrawn));

        assertThat(again.publishedVersion()).isEqualTo(1);
        assertThat(versions(again)).hasSize(1);
        assertThat(own(ada)).hasSize(1);
    }

    @Test
    void shouldLeaveThePlanAsItIsWhenARequestChangesNothing() {
        var published = published();

        for (var same : List.of(
                ok(save(published, PLAN)),
                ok(publish(published)),
                ok(audience(published, PlanAudience.WORKSPACE)),
                ok(noContact(published)))) {
            assertThat(same).isEqualTo(published);
        }
        for (String handler : List.of(
                "saveMentoringPlanDraft",
                "setMentoringPlanStatus",
                "setMentoringPlanAudience",
                "removeMentoringPlanContact")) {
            AuditedRequestCheck.acceptUnchanged(MentoringPlanController.class, handler);
        }
    }

    @Test
    void shouldContactNobodyWhenAdminsPublishNamePeopleWithdrawAndDelete() {
        var before = waysOut();

        var plan = ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada, bo));
        plan = ok(publish(ok(contact(plan, cy))));
        plan = ok(publish(ok(save(plan, OTHER))));
        plan = ok(status(ok(noContact(plan)), MentoringPlanStatus.WITHDRAWN));
        delete(plan, plan.revision()).expectStatus().isNoContent().expectBody(Void.class);

        // Only new rows count: a listener of the setup can still finish and take its own event away.
        assertThat(waysOut()).isSubsetOf(before);
    }

    @Test
    void shouldHideWhoElseThePlanIsFor() {
        var alone = ok(publish(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada))));
        String withoutBo = text(ask(HttpMethod.GET, ada, "/mentoring-plans", null));

        ok(audience(alone, PlanAudience.NAMED_PEOPLE, ada, bo));

        assertThat(text(ask(HttpMethod.GET, ada, "/mentoring-plans", null))).isEqualTo(withoutBo);
        assertThat(text(ask(HttpMethod.GET, ada, "/mentoring-plans/" + alone.id(), null)))
                .doesNotContain("Bo Hidden", "Ina Instructor", "NAMED_PEOPLE");

        // To a member whom the plan does not name, it is like a plan that nobody ever made.
        assertThat(own(cy)).isEmpty();
        assertThat(refusal(ask(HttpMethod.GET, cy, "/mentoring-plans/" + alone.id(), null)))
                .isEqualTo(refusal(ask(HttpMethod.GET, cy, "/mentoring-plans/" + UUID.randomUUID(), null)));
        for (UUID any : List.of(alone.id(), UUID.randomUUID())) {
            ask(HttpMethod.DELETE, cy, "/mentoring-plans/" + any + "/contact", null)
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldShowAPlanForNamedPeopleInTheSameShapeAndOrderAsOneForEverybody() {
        var early = new PlanDocument(
                "Warm up",
                PLAN.goal(),
                PLAN.startsOn().minusDays(7),
                PLAN.endsOn(),
                PLAN.timeZone(),
                PLAN.milestones(),
                PLAN.moments());
        ok(publish(create(PLAN)));
        ok(publish(ok(audience(create(early), PlanAudience.NAMED_PEOPLE, ada))));

        var seen = list(ask(HttpMethod.GET, ada, "/mentoring-plans", null));

        assertThat(own(ada)).extracting(own -> own.plan().name()).containsExactly("Warm up", "First release");
        assertThat(seen).hasSize(2);
        assertThat(seen.getFirst().keySet()).isEqualTo(seen.getLast().keySet());
    }

    @Test
    void shouldLetTheContactTakeTheirNameOffForEveryReader() {
        var plan = ok(publish(ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada)), bo))));
        assertThat(own(ada)).singleElement().satisfies(seen -> {
            assertThat(seen.contactName()).isEqualTo("Bo Hidden");
            assertThat(seen.youAreContact()).isFalse();
        });
        assertThat(own(bo))
                .singleElement()
                .satisfies(seen -> assertThat(seen.youAreContact()).isTrue());

        assertThat(own(cy)).as("a contact opens the plan for nobody else").isEmpty();
        ask(HttpMethod.DELETE, ada, "/mentoring-plans/" + plan.id() + "/contact", null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(get(plan)).as("nobody takes off the name of another person").isEqualTo(plan);

        for (int time = 0; time < 2; time++) {
            ask(HttpMethod.DELETE, bo, "/mentoring-plans/" + plan.id() + "/contact", null)
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
        }

        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(seen.contactName()).isNull());
        assertThat(own(bo)).as("the plan is not for Bo").isEmpty();
        assertThat(get(plan).contact()).isNull();
        assertThat(rows("CONTACT")).isEmpty();
        // An admin who still sees the name must look again before a change can bring it back.
        save(plan, OTHER).expectStatus().isEqualTo(409).expectBody(Void.class);
    }

    @Test
    void shouldTakeTheContactOffOnlyWhenTheAdminSaysSo() {
        var plan = ok(contact(create(PLAN), bo));

        for (String body : List.of(
                "{\"revision\":" + plan.revision() + "}",
                "{\"revision\":" + plan.revision() + ",\"accountId\":null}")) {
            ask(HttpMethod.PUT, admin, at(plan, "/contact"), body)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        assertThat(get(plan)).isEqualTo(plan);

        var without = ok(noContact(plan));

        assertThat(without.contact()).isNull();
        assertThat(rows("CONTACT")).isEmpty();
        noContact(plan).expectStatus().isEqualTo(409).expectBody(Void.class);
    }

    @Test
    void shouldShowAContactNothingOfAPlanThatIsNotPublished() {
        var plan = ok(contact(create(PLAN), bo));

        assertThat(own(bo)).isEmpty();
        assertThat(refusal(ask(HttpMethod.GET, bo, "/mentoring-plans/" + plan.id(), null)))
                .isEqualTo(refusal(ask(HttpMethod.GET, bo, "/mentoring-plans/" + UUID.randomUUID(), null)));
    }

    @Test
    void shouldCountTheDaysOfAMemberFromTheDayTheyJoinedInTheTimeZoneOfThePlan() {
        var afterJoining = new Milestone("settled", "First week done", null, BigDecimal.TEN);
        ok(publish(create(Plans.plan(List.of(Plans.MERGED, afterJoining), List.of()))));
        // 23:30 in UTC is the next day in Berlin.
        jdbc.update(
                "UPDATE membership SET joined_at = TIMESTAMPTZ '2027-01-04 23:30:00Z' WHERE workspace_id = ? AND account_id = ?",
                workspace,
                ada);

        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(seen.dates())
                        .containsExactly(
                                new OwnDateDTO("merged", Objects.requireNonNull(Plans.MERGED.date())),
                                new OwnDateDTO("settled", LocalDate.of(2027, 1, 15))));
    }

    @Test
    void shouldForgetWhoLeavesTheWorkspaceAndNotNameThemAgainWhenTheyComeBack() {
        long second = member(course, "Ivo Instructor", WorkspaceRole.ADMIN);
        var plan = ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada, bo)), ada));
        plan = ok(publish(plan, second));

        workspaceMembershipService.leave(workspace, ada);
        workspaceMembershipService.leave(workspace, second);

        var left = get(plan);
        assertThat(left.people()).containsExactly(person(bo, "Bo Hidden"));
        assertThat(left.contact()).isNull();
        assertThat(left.publishedBy())
                .as("who published is a fact, and goes with the erasure of the person")
                .isEqualTo(person(second, "Ivo Instructor"));
        workspaceMembershipService.createMembership(course, ada, WorkspaceRole.MEMBER);
        assertThat(own(ada)).isEmpty();
        assertThat(rows("AUDIENCE")).containsExactly(bo);
    }

    @Test
    void shouldKeepNoNameOfAPersonWhoLeavesWhileAnAdminNamesThem() throws Exception {
        var plan = create(PLAN);
        var leaving =
                HeldTransaction.holdIn(transactions, jdbc, () -> workspaceMembershipService.leave(workspace, ada));
        var naming = CompletableFuture.supplyAsync(
                () -> statusOf(audience(plan, PlanAudience.NAMED_PEOPLE, ada)), Thread::startVirtualThread);
        leaving.commitAfter(naming);
        assertThat(naming.join()).isEqualTo(400);

        var namingBo = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.setContact(workspace, plan.id(), plan.revision(), bo));
        var boLeaves = CompletableFuture.runAsync(
                () -> workspaceMembershipService.leave(workspace, bo), Thread::startVirtualThread);
        namingBo.commitAfter(boLeaves);
        boLeaves.join();

        assertThat(owner.queryForList("SELECT account_id FROM mentoring_plan_person", Long.class))
                .isEmpty();
    }

    /**
     * An erasure takes the key of its person and then locks account rows, also the row of the admin who authorized it.
     * A plan that names both must not hold a row while it waits for the key.
     */
    @Test
    void shouldLockNoAccountWhileItWaitsForAPersonWhomAnErasureHolds() throws Exception {
        var plan = create(PLAN);
        long first = unclaimed("Abe Author", "7001");
        var erased = identity("7002");
        long second = unclaimed("Bea Builder", "7002");
        assertThat(first).isLessThan(second);
        var erasing = HeldTransaction.holdIn(transactions, jdbc, () -> removals.holdForErasure(List.of(erased)));

        var naming = CompletableFuture.supplyAsync(
                () -> ok(audience(plan, PlanAudience.NAMED_PEOPLE, first, second)), Thread::startVirtualThread);
        erasing.commitAfter(naming, () -> {
            assertThat(erasing.blockedStatements()).as("the naming waits").hasSize(1);
            assertThat(owner.queryForList(
                            "SELECT id FROM account WHERE id IN (?, ?) ORDER BY id FOR NO KEY UPDATE SKIP LOCKED",
                            Long.class,
                            first,
                            second))
                    .containsExactly(first, second);
        });

        assertThat(naming.join().people()).containsExactly(person(first, "Abe Author"), person(second, "Bea Builder"));
    }

    @Test
    void shouldExportOnlyThePersonsPartAndForgetThePersonInEveryWorkspace() {
        var other = workspace("other");
        long otherAdmin = member(other, "Otto Other", WorkspaceRole.ADMIN);
        workspaceMembershipService.createMembership(other, admin, WorkspaceRole.MEMBER);
        var here = ok(publish(ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada, admin)), bo))));
        UUID there = plans.create(id(other), PLAN).id();
        plans.setContact(id(other), there, get(other, otherAdmin, there).revision(), admin);

        var store = personStore.contributors().getFirst();
        var scope = new PersonScope(admin, List.of(), List.of());
        List<JsonNode> exported = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(admin);
            var selection = store.select(scope);
            assertThat(selection.rows()).hasSize(3);
            return store.export(selection, scope);
        }));

        assertThat(exported)
                .extracting(row ->
                        row.path("plan_id").asString() + " " + row.path("role").asString())
                .containsExactlyInAnyOrder(here.id() + " AUDIENCE", here.id() + " PUBLISHER", there + " CONTACT");
        assertThat(exported)
                .allSatisfy(row -> assertThat(row.propertyNames())
                        .containsExactlyInAnyOrder("plan_id", "role", "workspace_id", "created_at"));

        personData.eraseForAccount(admin);

        assertThat(owner.queryForList(
                        "SELECT role FROM mentoring_plan_person WHERE account_id = ?", String.class, admin))
                .isEmpty();
        assertThat(rows("AUDIENCE")).containsExactly(ada);
        assertThat(rows("CONTACT")).containsExactly(bo);
        assertThat(own(ada)).as("the plan itself stays").hasSize(1);
        assertThat(owner.queryForList(
                        "SELECT actor_account_id FROM config_audit_event WHERE entity_type = 'MENTORING_PLAN' AND entity_id = ?",
                        Long.class,
                        here.id().toString()))
                .isNotEmpty()
                .containsOnlyNulls();
    }

    @Test
    void shouldAuditEachChangeByAnAdminWithoutSayingWhomThePlanNames() {
        var plan = ok(publish(ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada, bo)), cy))));
        plan = ok(status(plan, MentoringPlanStatus.WITHDRAWN));
        delete(plan, plan.revision()).expectStatus().isNoContent().expectBody(Void.class);

        var entries = jdbc.queryForList(
                "SELECT action, actor_account_id, concat_ws(' ', old_value, new_value) AS said FROM config_audit_event"
                        + " WHERE entity_type = 'MENTORING_PLAN' AND entity_id = ? AND workspace_id = ? ORDER BY id",
                plan.id().toString(),
                workspace);

        assertThat(entries)
                .extracting(entry -> entry.get("action"))
                .containsExactly("CREATED", "UPDATED", "UPDATED", "UPDATED", "UPDATED", "DELETED");
        assertThat(entries).allSatisfy(entry -> assertThat(entry).containsEntry("actor_account_id", admin));
        assertThat(entries.get(1).get("said"))
                .asString()
                .contains("\"namedPeople\":2")
                .doesNotContain("Ada", "Bo");
        assertThat(entries.get(2).get("said"))
                .asString()
                .contains("\"hasContact\":true")
                .doesNotContain("Cy");
        for (String key : List.of("accountId", "people", "contact\"", "publishedBy")) {
            assertThat(entries)
                    .extracting(entry -> String.valueOf(entry.get("said")))
                    .noneMatch(said -> said.contains(key));
        }
    }

    @Test
    void shouldNameOnlyMembersAndAnswerTheSameForAnAccountThatDoesNotExist() {
        long outsider = id(persistAccount("Oz Outsider"));
        long invited = unclaimed("Uma Unclaimed", "7003");
        var plan = create(PLAN);

        assertThat(problem(audience(plan, PlanAudience.NAMED_PEOPLE, outsider), 400))
                .isEqualTo(problem(audience(plan, PlanAudience.NAMED_PEOPLE, 999_999_999_999L), 400));
        assertThat(problem(contact(plan, outsider), 400))
                .isEqualTo(problem(contact(plan, 999_999_999_999L), 400))
                .as("a contact who never signed in cannot take their name off")
                .isEqualTo(problem(contact(plan, invited), 400));

        assertThat(ok(audience(plan, PlanAudience.NAMED_PEOPLE, invited)).people())
                .containsExactly(person(invited, "Uma Unclaimed"));
    }

    @Test
    void shouldRefuseAPublishedPlanForNobody() {
        var plan = ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE));
        assertThat(problem(publish(plan), 400).get("detail")).asString().contains("names nobody");

        var published = ok(publish(ok(audience(plan, PlanAudience.NAMED_PEOPLE, ada))));

        audience(published, PlanAudience.NAMED_PEOPLE)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        audience(published, PlanAudience.WORKSPACE, ada)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        status(published, MentoringPlanStatus.DRAFT)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(get(published)).isEqualTo(published);
        assertThat(ok(audience(published, PlanAudience.WORKSPACE)).people()).isEmpty();
        assertThat(own(cy)).hasSize(1);
    }

    @Test
    void shouldLetOneOfTwoSavesAtTheSameTimeWin() throws Exception {
        var plan = create(PLAN);
        var first = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.saveDraft(workspace, plan.id(), plan.revision(), OTHER));

        var second = CompletableFuture.supplyAsync(
                () -> problem(save(plan, named("Third release")), 409), Thread::startVirtualThread);
        first.commitAfter(second);

        assertThat(second.join().get("type")).asString().endsWith("changed-since-shown");
        assertThat(get(plan).draft()).isEqualTo(OTHER);
    }

    @Test
    void shouldNeverPublishADraftThatTheAdminDidNotSee() throws Exception {
        var plan = create(PLAN);
        var saving = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.saveDraft(workspace, plan.id(), plan.revision(), OTHER));

        var publishing = CompletableFuture.supplyAsync(() -> statusOf(publish(plan)), Thread::startVirtualThread);
        saving.commitAfter(publishing);

        assertThat(publishing.join()).isEqualTo(409);
        assertThat(get(plan).status()).isEqualTo(MentoringPlanStatus.DRAFT);

        var seen = get(plan);
        var publishingFirst = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.publish(workspace, plan.id(), seen.revision(), admin));
        var savingSecond = CompletableFuture.supplyAsync(() -> statusOf(save(seen, PLAN)), Thread::startVirtualThread);
        publishingFirst.commitAfter(savingSecond);

        assertThat(savingSecond.join()).isEqualTo(409);
        assertThat(get(plan).draft()).isEqualTo(OTHER);
        assertThat(own(ada)).extracting(OwnMentoringPlanDTO::plan).containsExactly(OTHER);
    }

    @Test
    void shouldDeleteThePlanThatTheAdminSawWithItsVersionsAndNames() {
        var seen = ok(publish(ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada)), bo))));
        var changed = ok(save(seen, OTHER));

        delete(seen, seen.revision()).expectStatus().isEqualTo(409).expectBody(Void.class);
        delete(changed, changed.revision()).expectStatus().isNoContent().expectBody(Void.class);

        ask(HttpMethod.GET, admin, at(seen, ""), null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(own(ada)).isEmpty();
        for (String table : List.of("mentoring_plan", "mentoring_plan_version", "mentoring_plan_person")) {
            assertThat(owner.queryForObject("SELECT count(*) FROM " + table, Long.class))
                    .as(table)
                    .isZero();
        }
    }

    @Test
    void shouldGiveNothingToAMemberAnotherWorkspaceOrASignedOutCaller() {
        var plan = published();
        long outsider = member(workspace("other"), "Otto Other", WorkspaceRole.ADMIN);
        String csrf = TestAuthUtils.fetchCsrfToken(client);
        long revision = plan.revision();
        var requests = List.of(
                new Request(HttpMethod.GET, "/admin/mentoring-plans", null),
                new Request(HttpMethod.GET, at(plan, ""), null),
                new Request(HttpMethod.GET, at(plan, "/preview"), null),
                new Request(HttpMethod.GET, at(plan, "/versions"), null),
                new Request(HttpMethod.GET, at(plan, "/versions/1"), null),
                new Request(HttpMethod.POST, "/admin/mentoring-plans", new CreateMentoringPlanRequestDTO(PLAN)),
                new Request(HttpMethod.PUT, at(plan, "/draft"), new SaveMentoringPlanDraftRequestDTO(revision, OTHER)),
                new Request(
                        HttpMethod.PUT,
                        at(plan, "/audience"),
                        new SetMentoringPlanAudienceRequestDTO(
                                revision, PlanAudience.NAMED_PEOPLE, List.of(Long.toString(ada)))),
                new Request(
                        HttpMethod.PUT,
                        at(plan, "/contact"),
                        new SetMentoringPlanContactRequestDTO(revision, Long.toString(ada))),
                new Request(
                        HttpMethod.PATCH,
                        at(plan, "/status"),
                        new SetMentoringPlanStatusRequestDTO(revision, MentoringPlanStatus.WITHDRAWN)),
                new Request(HttpMethod.DELETE, at(plan, "/contact?revision=" + revision), null),
                new Request(HttpMethod.DELETE, at(plan, "?revision=" + revision), null));

        for (var request : requests) {
            assertThat(statusOf(ask(request.method(), ada, request.path(), request.body())))
                    .as("%s as a member", request)
                    .isEqualTo(403);
            assertThat(statusOf(ask(request.method(), outsider, request.path(), request.body())))
                    .as("%s from another workspace", request)
                    .isEqualTo(404);
            var signedOut = client.method(request.method())
                    .uri("/workspaces/" + course.getWorkspaceSlug() + request.path())
                    .headers(TestAuthUtils.withCsrf(csrf));
            assertThat(statusOf(send(signedOut, request.body())))
                    .as("%s signed out", request)
                    .isEqualTo(401);
        }
        assertThat(get(plan)).isEqualTo(plan);
        ask(HttpMethod.GET, outsider, "/mentoring-plans", null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /**
     * The admin of one workspace gets nothing with the ID of a plan of another one. The plan counts before the person: the
     * answer is the same when the person is no member either.
     */
    @Test
    void shouldNotFindThePlanOfAnotherWorkspace() {
        var plan = published();
        var other = workspace("other");
        long otherAdmin = member(other, "Otto Other", WorkspaceRole.ADMIN);

        for (UUID any : List.of(plan.id(), UUID.randomUUID())) {
            ask(HttpMethod.GET, otherAdmin, other, "/admin/mentoring-plans/" + any, null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.DELETE,
                            otherAdmin,
                            other,
                            "/admin/mentoring-plans/" + any + "?revision=" + plan.revision(),
                            null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.DELETE,
                            otherAdmin,
                            other,
                            "/admin/mentoring-plans/" + any + "/contact?revision=" + plan.revision(),
                            null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.PUT,
                            otherAdmin,
                            other,
                            "/admin/mentoring-plans/" + any + "/audience",
                            new SetMentoringPlanAudienceRequestDTO(
                                    plan.revision(), PlanAudience.NAMED_PEOPLE, List.of(Long.toString(ada))))
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.PUT,
                            otherAdmin,
                            other,
                            "/admin/mentoring-plans/" + any + "/contact",
                            new SetMentoringPlanContactRequestDTO(plan.revision(), Long.toString(ada)))
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        assertThat(list(ask(HttpMethod.GET, otherAdmin, other, "/mentoring-plans", null)))
                .isEmpty();
        assertThat(get(plan)).isEqualTo(plan);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"draft\":null}",
                "{\"draft\":{\"audience\":\"WORKSPACE\"}}",
                "{\"draft\":{\"startsOn\":\"someday\"}}",
                "{\"draft\":{\"name\":\"a\\u0000b\"}}",
                "{\"draft\":{\"milestones\":[{\"daysAfterJoining\":1e400}]}}"
            })
    void shouldRefuseADraftThatThePlanCannotHold(String body) {
        ask(HttpMethod.POST, admin, "/admin/mentoring-plans", body)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseADraftThatIsTooLongAndAChangeWithoutARevision() {
        var plan = create(PLAN);

        save(plan, named("n".repeat(100_000))).expectStatus().isBadRequest().expectBody(Void.class);
        ask(HttpMethod.PUT, admin, at(plan, "/draft"), Map.of("draft", PLAN))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(get(plan)).isEqualTo(plan);
    }

    private static PlanDocument named(String name) {
        return new PlanDocument(
                name, PLAN.goal(), PLAN.startsOn(), PLAN.endsOn(), PLAN.timeZone(), PLAN.milestones(), PLAN.moments());
    }

    private MentoringPlanDTO create(PlanDocument draft) {
        return body(
                ask(HttpMethod.POST, admin, "/admin/mentoring-plans", new CreateMentoringPlanRequestDTO(draft))
                        .expectStatus()
                        .isCreated(),
                MentoringPlanDTO.class);
    }

    private MentoringPlanDTO published() {
        return ok(publish(create(PLAN)));
    }

    private MentoringPlanDTO get(MentoringPlanDTO plan) {
        return get(course, admin, plan.id());
    }

    private MentoringPlanDTO get(Workspace in, long account, UUID plan) {
        return ok(ask(HttpMethod.GET, account, in, "/admin/mentoring-plans/" + plan, null));
    }

    private WebTestClient.ResponseSpec save(MentoringPlanDTO plan, PlanDocument draft) {
        return ask(
                HttpMethod.PUT,
                admin,
                at(plan, "/draft"),
                new SaveMentoringPlanDraftRequestDTO(plan.revision(), draft));
    }

    private WebTestClient.ResponseSpec publish(MentoringPlanDTO plan) {
        return publish(plan, admin);
    }

    private WebTestClient.ResponseSpec publish(MentoringPlanDTO plan, long as) {
        return ask(
                HttpMethod.PATCH,
                as,
                at(plan, "/status"),
                new SetMentoringPlanStatusRequestDTO(plan.revision(), MentoringPlanStatus.PUBLISHED));
    }

    private WebTestClient.ResponseSpec status(MentoringPlanDTO plan, MentoringPlanStatus status) {
        return ask(
                HttpMethod.PATCH,
                admin,
                at(plan, "/status"),
                new SetMentoringPlanStatusRequestDTO(plan.revision(), status));
    }

    private WebTestClient.ResponseSpec audience(MentoringPlanDTO plan, PlanAudience audience, long... accounts) {
        return ask(
                HttpMethod.PUT,
                admin,
                at(plan, "/audience"),
                new SetMentoringPlanAudienceRequestDTO(
                        plan.revision(),
                        audience,
                        Arrays.stream(accounts).mapToObj(Long::toString).toList()));
    }

    private WebTestClient.ResponseSpec contact(MentoringPlanDTO plan, long account) {
        return ask(
                HttpMethod.PUT,
                admin,
                at(plan, "/contact"),
                new SetMentoringPlanContactRequestDTO(plan.revision(), Long.toString(account)));
    }

    private WebTestClient.ResponseSpec noContact(MentoringPlanDTO plan) {
        return ask(HttpMethod.DELETE, admin, at(plan, "/contact?revision=" + plan.revision()), null);
    }

    private WebTestClient.ResponseSpec delete(MentoringPlanDTO plan, long revision) {
        return ask(HttpMethod.DELETE, admin, at(plan, "?revision=" + revision), null);
    }

    private MentoringPlanPreviewDTO preview(MentoringPlanDTO plan) {
        return body(ask(HttpMethod.GET, admin, at(plan, "/preview"), null), MentoringPlanPreviewDTO.class);
    }

    private MentoringPlanVersionDTO version(MentoringPlanDTO plan, int number) {
        return body(ask(HttpMethod.GET, admin, at(plan, "/versions/" + number), null), MentoringPlanVersionDTO.class);
    }

    private List<MentoringPlanVersionSummaryDTO> versions(MentoringPlanDTO plan) {
        return Objects.requireNonNull(ask(HttpMethod.GET, admin, at(plan, "/versions"), null)
                .expectStatus()
                .isOk()
                .expectBodyList(MentoringPlanVersionSummaryDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private List<OwnMentoringPlanDTO> own(long account) {
        return Objects.requireNonNull(ask(HttpMethod.GET, account, "/mentoring-plans", null)
                .expectStatus()
                .isOk()
                .expectBodyList(OwnMentoringPlanDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private static String at(MentoringPlanDTO plan, String below) {
        return "/admin/mentoring-plans/" + plan.id() + below;
    }

    private WebTestClient.ResponseSpec ask(HttpMethod method, long account, String path, @Nullable Object body) {
        return ask(method, account, course, path, body);
    }

    private WebTestClient.ResponseSpec ask(
            HttpMethod method, long account, Workspace in, String path, @Nullable Object body) {
        var request = client.method(method)
                .uri("/workspaces/" + in.getWorkspaceSlug() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account));
        return send(request, body);
    }

    private static WebTestClient.ResponseSpec send(WebTestClient.RequestBodySpec request, @Nullable Object body) {
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange();
    }

    private static MentoringPlanDTO ok(WebTestClient.ResponseSpec response) {
        return body(response.expectStatus().isOk(), MentoringPlanDTO.class);
    }

    private static <T> T body(WebTestClient.ResponseSpec response, Class<T> type) {
        return Objects.requireNonNull(response.expectBody(type).returnResult().getResponseBody());
    }

    private static int statusOf(WebTestClient.ResponseSpec response) {
        return response.expectBody(Void.class).returnResult().getStatus().value();
    }

    private static String text(WebTestClient.ResponseSpec response) {
        return body(response.expectStatus().isOk(), String.class);
    }

    private static List<Map<String, Object>> list(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .returnResult()
                .getResponseBody());
    }

    private static Map<String, Object> refusal(WebTestClient.ResponseSpec response) {
        return problem(response, 404);
    }

    /** The parts of the problem that could tell one refusal from another; its instance names the requested path. */
    private static Map<String, Object> problem(WebTestClient.ResponseSpec response, int status) {
        var body = Objects.requireNonNull(response.expectStatus()
                .isEqualTo(status)
                .expectBody(new ParameterizedTypeReference<LinkedHashMap<String, Object>>() {})
                .returnResult()
                .getResponseBody());
        body.keySet().retainAll(List.of("type", "title", "status", "detail"));
        return body;
    }

    private static PlanPersonDTO person(long account, String name) {
        return new PlanPersonDTO(Long.toString(account), name);
    }

    /** The accounts that the plans of the first workspace name in this role. */
    private List<@Nullable Long> rows(String role) {
        return owner.queryForList(
                "SELECT account_id FROM mentoring_plan_person WHERE workspace_id = ? AND role = ? ORDER BY account_id",
                Long.class,
                workspace,
                role);
    }

    private List<String> waysOut() {
        return WAYS_OUT.stream()
                .flatMap(table ->
                        owner.query("SELECT id FROM " + table, (row, n) -> table + " " + row.getString(1)).stream())
                .toList();
    }

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long member(Workspace in, String name, WorkspaceRole role) {
        long account = id(persistAccount(name));
        workspaceMembershipService.createMembership(in, account, role);
        return account;
    }

    /** A member whom the provider knows and who never signed in, as a sync brings them. */
    private long unclaimed(String name, String subject) {
        long account = registry.ensureHuman(identity(subject), name).requireAccountId();
        workspaceMembershipService.createMembership(course, account, WorkspaceRole.MEMBER);
        return account;
    }

    private PersonIdentity identity(String subject) {
        return new PersonIdentity(Objects.requireNonNull(ensureGitHubProvider().getId()), subject, null);
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
