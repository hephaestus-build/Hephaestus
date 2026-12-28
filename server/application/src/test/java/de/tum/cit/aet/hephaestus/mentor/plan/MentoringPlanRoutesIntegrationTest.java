package de.tum.cit.aet.hephaestus.mentor.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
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
import de.tum.cit.aet.hephaestus.mentor.plan.OwnMentoringPlanDTO.OwnMilestoneDTO;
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
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStatusFixture;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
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
    private OwnMentoringPlans ownPlans;

    @Autowired
    private MentoringPlanExportAdapter ownExport;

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
                .satisfies(seen -> assertThat(seen.ownMilestones())
                        .containsExactly(
                                unchanged("merged", Objects.requireNonNull(Plans.MERGED.date())),
                                unchanged("settled", LocalDate.of(2027, 1, 15))));
    }

    @Test
    void shouldLetAPersonChangeAMilestoneAndTakeEachChangeBack() {
        var plan = published();
        var before = own(ada);

        var done = milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0);
        assertThat(done.status()).isEqualTo(OwnMilestoneStatus.DONE);
        assertThat(done.doneAt()).isNotNull();
        assertThat(milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0))
                .as("a repeat keeps the time")
                .isEqualTo(done);
        var moved = milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 3);
        assertThat(moved.doneAt()).as("later days keep the time too").isEqualTo(done.doneAt());
        assertThat(moved.date()).isEqualTo(LocalDate.of(2027, 1, 18));
        assertThat(ownRows(ada)).as("one row for one milestone").hasSize(1);

        assertThat(milestone(ada, plan, "merged", OwnMilestoneStatus.OPEN, 3))
                .isEqualTo(new OwnMilestoneDTO(
                        "merged",
                        LocalDate.of(2027, 1, 15),
                        LocalDate.of(2027, 1, 18),
                        3,
                        OwnMilestoneStatus.OPEN,
                        null));
        var leftOut = milestone(ada, plan, "merged", OwnMilestoneStatus.LEFT_OUT, 0);
        assertThat(leftOut.status()).isEqualTo(OwnMilestoneStatus.LEFT_OUT);
        assertThat(leftOut.date()).isEqualTo(leftOut.planDate());

        for (int time = 0; time < 2; time++) milestone(ada, plan, "merged", OwnMilestoneStatus.OPEN, 0);
        assertThat(own(ada)).isEqualTo(before);
        assertThat(ownRows(ada)).as("a milestone as in the plan keeps no row").isEmpty();
    }

    @Test
    void shouldShowTheChangesOfAPersonToNobodyElse() {
        var plan = ok(publish(ok(contact(create(PLAN), cy))));
        List<String> staffReads = List.of(
                "/admin/mentoring-plans",
                at(plan, ""),
                at(plan, "/preview"),
                at(plan, "/versions"),
                at(plan, "/versions/1"));
        var staffBefore = staffReads.stream()
                .map(path -> text(ask(HttpMethod.GET, admin, path, null)))
                .toList();
        var boBefore = own(bo);
        var cyBefore = own(cy);
        var auditBefore = owner.queryForList("SELECT id FROM config_audit_event ORDER BY id", Long.class);
        var waysOutBefore = waysOut();

        milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 3);
        milestone(ada, plan, "release", OwnMilestoneStatus.LEFT_OUT, 0);

        assertThat(staffReads.stream()
                        .map(path -> text(ask(HttpMethod.GET, admin, path, null)))
                        .toList())
                .as("no change and no count of changes")
                .isEqualTo(staffBefore);
        assertThat(own(admin)).as("the admin's own view").isEqualTo(boBefore);
        assertThat(own(bo)).isEqualTo(boBefore);
        assertThat(own(cy)).as("the person to ask").isEqualTo(cyBefore);
        assertThat(owner.queryForList("SELECT id FROM config_audit_event ORDER BY id", Long.class))
                .isEqualTo(auditBefore);
        assertThat(waysOut()).isSubsetOf(waysOutBefore);
    }

    /** The database itself refuses, whatever a query says. */
    @Test
    void shouldLetTheDatabaseShowAChangeOnlyToItsPerson() {
        var plan = published();
        milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0);
        String all = "SELECT account_id FROM mentoring_plan_person_milestone";

        assertThat(asOwner(ada, () -> jdbc.queryForList(all, Long.class))).containsExactly(ada);
        assertThat(asOwner(bo, () -> jdbc.queryForList(all, Long.class))).isEmpty();
        assertThat(jdbc.queryForList(all, Long.class)).as("nobody is bound").isEmpty();
        assertThat(asOwner(bo, () -> jdbc.update("UPDATE mentoring_plan_person_milestone SET days_later = 1")))
                .isZero();
        assertThatThrownBy(() -> asOwner(
                        bo,
                        () -> jdbc.update(
                                "INSERT INTO mentoring_plan_person_milestone"
                                        + " (account_id, plan_id, milestone, workspace_id, days_later, left_out)"
                                        + " VALUES (?, ?, 'release', ?, 3, false)",
                                ada,
                                plan.id(),
                                workspace)))
                .rootCause()
                .hasMessageContaining("row-level security");
        String seen = "SELECT plan_id FROM own_mentoring_plans(?, NULL)";
        assertThat(jdbc.queryForList(seen, UUID.class, workspace))
                .as("nobody is bound")
                .isEmpty();
        long outsider = id(persistAccount("Oz Outsider"));
        assertThat(asOwner(outsider, () -> jdbc.queryForList(seen, UUID.class, workspace)))
                .as("no member")
                .isEmpty();
    }

    @Test
    void shouldGiveTheDatabaseTheAudienceAndKeepOneSeenVersionPerMember() {
        var plan = ok(publish(ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada)), bo))));
        String audience = "SELECT in_audience FROM public.own_mentoring_plans(?, NULL) WHERE plan_id = ?";
        assertThat(asOwner(ada, () -> jdbc.queryForList(audience, Boolean.class, workspace, plan.id())))
                .containsExactly(true);
        assertThat(asOwner(bo, () -> jdbc.queryForList(audience, Boolean.class, workspace, plan.id())))
                .containsExactly(false);
        assertThat(asOwner(cy, () -> jdbc.queryForList(audience, Boolean.class, workspace, plan.id())))
                .isEmpty();
        var both = ok(audience(plan, PlanAudience.NAMED_PEOPLE, ada, bo));
        assertThat(asOwner(bo, () -> jdbc.queryForList(audience, Boolean.class, workspace, both.id())))
                .containsExactly(true);

        var before = own(ada).getFirst();
        assertThat(before.homeNew()).isTrue();
        ownPlans.markSeen(workspace, both.id(), before.publishedVersion(), ada);
        assertThat(own(ada).getFirst().homeNew()).isFalse();
        assertThat(own(bo).getFirst().homeNew()).isTrue();
        var next = ok(publish(ok(save(both, OTHER))));
        var changed = own(ada).getFirst();
        assertThat(changed.homeNew()).isTrue();
        ownPlans.markSeen(workspace, next.id(), changed.publishedVersion(), ada);
        ownPlans.markSeen(workspace, next.id(), before.publishedVersion(), ada);
        assertThat(own(ada).getFirst().homeNew()).isFalse();
        workspaceMembershipService.leave(workspace, ada);
        assertThat(asOwner(ada, () -> jdbc.queryForList(audience, Boolean.class, workspace, next.id())))
                .isEmpty();

        var receipts = personStore.contributors().getLast();
        var scope = new PersonScope(ada, List.of(), List.of());
        assertThat(asOwner(ada, () -> PersonDataBundles.records(receipts, receipts.select(scope), scope)))
                .extracting(row -> row.path("version").asInt())
                .containsExactly(changed.publishedVersion());
        personData.eraseForAccount(ada);
        assertThat(owner.queryForList(
                        "SELECT account_id FROM mentoring_plan_seen WHERE account_id = ?", Long.class, ada))
                .isEmpty();
    }

    @Test
    void shouldTakeBackOnlyTheSameCompletionAndKeepTheMembersMovedDate() {
        var plan = published();
        var moved = milestone(ada, plan, "merged", OwnMilestoneStatus.OPEN, 3);
        var path = "/mentoring-plans/" + plan.id() + "/milestones/merged/done";
        var first = homeMilestone(ask(HttpMethod.PUT, ada, path, null));
        assertThat(first.status()).isEqualTo(OwnMilestoneStatus.DONE);
        assertThat(first.date()).isEqualTo(moved.date());
        assertThat(homeMilestone(ask(HttpMethod.PUT, ada, path, null))).isEqualTo(first);

        assertThat(homeMilestone(ask(HttpMethod.DELETE, ada, path + "?doneAt=" + first.doneAt(), null)))
                .isEqualTo(moved);
        var next = homeMilestone(ask(HttpMethod.PUT, ada, path, null));
        assertThat(next.doneAt()).isAfter(first.doneAt());
        assertThat(homeMilestone(ask(HttpMethod.DELETE, ada, path + "?doneAt=" + first.doneAt(), null)))
                .isEqualTo(next);
        var leftOut = milestone(ada, plan, "merged", OwnMilestoneStatus.LEFT_OUT, 3);
        assertThat(homeMilestone(ask(HttpMethod.PUT, ada, path, null))).isEqualTo(leftOut);
    }

    private static OwnMilestoneDTO homeMilestone(WebTestClient.ResponseSpec response) {
        return body(response.expectStatus().isOk(), OwnMentoringPlanDTO.class).ownMilestones().stream()
                .filter(row -> row.milestone().equals("merged"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldReadOnlyPlansOfCurrentActiveTeamMembershipsFromHome() {
        var first = published();
        var other = workspace("other-home");
        workspaceMembershipService.createMembership(other, admin, WorkspaceRole.ADMIN);
        workspaceMembershipService.createMembership(other, ada, WorkspaceRole.MEMBER);
        var draft = body(
                ask(HttpMethod.POST, admin, other, "/admin/mentoring-plans", new CreateMentoringPlanRequestDTO(OTHER))
                        .expectStatus()
                        .isCreated(),
                MentoringPlanDTO.class);
        var second = ok(ask(
                HttpMethod.PATCH,
                admin,
                other,
                at(draft, "/status"),
                new SetMentoringPlanStatusRequestDTO(draft.revision(), MentoringPlanStatus.PUBLISHED)));

        assertThat(homePlans(ada)).containsExactlyInAnyOrder(first.id(), second.id());
        workspaceMembershipService.leave(other.getId(), ada);
        assertThat(homePlans(ada)).containsExactly(first.id());
        workspaceMembershipService.createMembership(other, ada, WorkspaceRole.MEMBER);
        assertThat(homePlans(ada)).containsExactlyInAnyOrder(first.id(), second.id());
        workspaces.saveAndFlush(WorkspaceStatusFixture.withStatus(other, Workspace.WorkspaceStatus.SUSPENDED));
        assertThat(homePlans(ada)).containsExactly(first.id());
    }

    private List<UUID> homePlans(long account) {
        var response = client.get()
                .uri("/user/home/plans")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
        return body(response.expectStatus().isOk(), HomeReads.HomePlansDTO.class).plans().stream()
                .map(row -> row.plan().id())
                .toList();
    }

    @Test
    void shouldMoveThePersonsDateAlongWhenTheDateOfThePlanMoves() {
        var plan = published();
        assertThat(milestone(ada, plan, "merged", OwnMilestoneStatus.OPEN, 3).date())
                .isEqualTo(LocalDate.of(2027, 1, 18));
        var moved = new Milestone("merged", "First change merged", LocalDate.of(2027, 1, 20), null);

        ok(publish(ok(save(plan, Plans.plan(List.of(moved, Plans.RELEASE), List.of())))));

        assertThat(own(ada).getFirst().ownMilestones().getFirst())
                .isEqualTo(new OwnMilestoneDTO(
                        "merged",
                        LocalDate.of(2027, 1, 20),
                        LocalDate.of(2027, 1, 23),
                        3,
                        OwnMilestoneStatus.OPEN,
                        null));
        assertThat(milestone(ada, plan, "release", OwnMilestoneStatus.OPEN, 365).date())
                .as("a person can need longer than the plan")
                .isAfter(PLAN.endsOn());
    }

    @Test
    void shouldKeepAChangeWithoutEffectWhileTheNewVersionLeavesItsMilestoneOut() {
        var plan = published();
        milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0);
        milestone(ada, plan, "release", OwnMilestoneStatus.OPEN, 5);
        var before = own(ada).getFirst().ownMilestones();

        var without = ok(publish(ok(save(plan, Plans.plan(List.of(Plans.RELEASE), List.of())))));

        assertThat(own(ada).getFirst().ownMilestones()).containsExactly(before.getLast());
        assertThat(problem(change(ada, plan.id(), "merged", OwnMilestoneStatus.OPEN, 0), 404)
                        .get("detail"))
                .isEqualTo("This plan has no such milestone.");

        ok(publish(ok(save(without, PLAN))));

        assertThat(own(ada).getFirst().ownMilestones()).isEqualTo(before);
    }

    /** What the member may not see answers like a plan that nobody ever made. The person to ask may change it too. */
    @Test
    void shouldTakeAChangeOnlyForAPublishedPlanThatThePersonSees() {
        var plan = ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada)), bo));
        var absent = problem(change(ada, UUID.randomUUID(), "merged", OwnMilestoneStatus.DONE, 0), 404);
        assertThat(problem(change(ada, plan.id(), "merged", OwnMilestoneStatus.DONE, 0), 404))
                .as("a draft")
                .isEqualTo(absent);

        plan = ok(publish(plan));
        assertThat(problem(change(cy, plan.id(), "merged", OwnMilestoneStatus.DONE, 0), 404))
                .as("a plan for others")
                .isEqualTo(absent);
        var other = workspace("other");
        workspaceMembershipService.createMembership(other, ada, WorkspaceRole.MEMBER);
        assertThat(problem(
                        ask(
                                HttpMethod.PUT,
                                ada,
                                other,
                                "/mentoring-plans/" + plan.id() + "/milestones/merged",
                                new SetOwnMilestoneRequestDTO(OwnMilestoneStatus.DONE, BigDecimal.ZERO)),
                        404))
                .as("a plan of another workspace")
                .isEqualTo(absent);
        assertThat(milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0).status())
                .isEqualTo(OwnMilestoneStatus.DONE);
        assertThat(milestone(bo, plan, "merged", OwnMilestoneStatus.DONE, 0).status())
                .isEqualTo(OwnMilestoneStatus.DONE);
        ask(HttpMethod.PUT, bo, "/mentoring-plans/" + plan.id() + "/milestones/merged/done", null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        ok(status(plan, MentoringPlanStatus.WITHDRAWN));
        assertThat(problem(change(ada, plan.id(), "merged", OwnMilestoneStatus.OPEN, 0), 404))
                .as("a withdrawn plan")
                .isEqualTo(absent);
        assertThat(ownRows(ada)).as("the change waits for the plan").hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"status\":\"DONE\"}",
                "{\"daysLater\":3}",
                "{\"status\":\"FINISHED\",\"daysLater\":0}",
                "{\"status\":\"OPEN\",\"daysLater\":-1}",
                "{\"status\":\"OPEN\",\"daysLater\":366}",
                "{\"status\":\"OPEN\",\"daysLater\":0.5}",
                "{\"status\":\"OPEN\",\"daysLater\":99999999999}"
            })
    void shouldRefuseAChangeThatSaysTooLittleOrTooMuch(String body) {
        var plan = published();

        ask(HttpMethod.PUT, ada, "/mentoring-plans/" + plan.id() + "/milestones/merged", body)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(ownRows(ada)).isEmpty();
    }

    @Test
    void shouldKeepTheChangesOfAPersonWhoLeavesAndCountThemAgainWhenTheyComeBack() {
        var plan = published();
        milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0);
        var before = own(ada);

        workspaceMembershipService.leave(workspace, ada);

        change(ada, plan.id(), "merged", OwnMilestoneStatus.OPEN, 0)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        workspaceMembershipService.createMembership(course, ada, WorkspaceRole.MEMBER);
        assertThat(own(ada)).isEqualTo(before);
    }

    @Test
    void shouldExportThePersonsOwnChangesAndEraseThemInEveryWorkspace() {
        var here = published();
        var other = workspace("other");
        long otherAdmin = member(other, "Otto Other", WorkspaceRole.ADMIN);
        workspaceMembershipService.createMembership(other, ada, WorkspaceRole.MEMBER);
        UUID there = plans.create(id(other), PLAN).id();
        plans.publish(id(other), there, get(other, otherAdmin, there).revision(), otherAdmin);
        var done = milestone(ada, here, "merged", OwnMilestoneStatus.DONE, 3);
        ownPlans.setMilestone(id(other), there, "release", ada, OwnMilestoneStatus.LEFT_OUT, 0);
        milestone(bo, here, "merged", OwnMilestoneStatus.LEFT_OUT, 0);
        workspaceMembershipService.leave(id(other), ada);

        assertThat(asOwner(ada, () -> ownExport.milestones(ada)))
                .containsExactlyInAnyOrder(
                        new MentoringPlanExportAdapter.Milestone(
                                course.getWorkspaceSlug(), here.id(), "merged", 3, false, done.doneAt()),
                        new MentoringPlanExportAdapter.Milestone(
                                other.getWorkspaceSlug(), there, "release", 0, true, null));
        var store = personStore.contributors().stream()
                .filter(contributor -> contributor.store().equals("mentoring_plan_person_milestone"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(ada, List.of(), List.of());
        assertThat(asOwner(ada, () -> PersonDataBundles.records(store, store.select(scope), scope)))
                .extracting(row -> row.path("milestone").asString())
                .containsExactlyInAnyOrder("merged", "release");

        personData.eraseForAccount(ada);

        assertThat(ownRows(ada)).isEmpty();
        assertThat(ownRows(bo)).hasSize(1);
    }

    @Test
    void shouldKeepNoChangeOfAPersonWhomAnErasureTakesInTheMeantime() throws Exception {
        var plan = published();
        var changing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ownPlans.setMilestone(workspace, plan.id(), "merged", ada, OwnMilestoneStatus.DONE, 0));

        var erasing = CompletableFuture.runAsync(() -> personData.eraseForAccount(ada));
        changing.commitAfter(erasing);
        erasing.join();

        assertThat(ownRows(ada)).isEmpty();
    }

    @Test
    void shouldRefuseTheChangeOfAPersonWhoseErasureCameFirst() throws Exception {
        var plan = published();
        var erasing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE account SET status = 'DELETING', deleted_at = CURRENT_TIMESTAMP WHERE id = ?", ada));

        var changing = CompletableFuture.supplyAsync(
                () -> problem(change(ada, plan.id(), "merged", OwnMilestoneStatus.DONE, 0), 403));
        erasing.commitAfter(changing);

        assertThat(changing.join().get("detail")).isEqualTo("Your account cannot change a plan now.");
        assertThat(ownRows(ada)).isEmpty();
    }

    /** Whoever comes second sees what the first one did. */
    @Test
    void shouldTakeNoChangeForAPlanOrAMemberThatIsGoneInTheMeantime() throws Exception {
        var plan = published();
        var withdrawing =
                HeldTransaction.holdIn(transactions, jdbc, () -> plans.withdraw(workspace, plan.id(), plan.revision()));
        var whileWithdrawn = CompletableFuture.supplyAsync(
                () -> statusOf(change(ada, plan.id(), "merged", OwnMilestoneStatus.DONE, 0)));
        withdrawing.commitAfter(whileWithdrawn);
        assertThat(whileWithdrawn.join()).isEqualTo(404);

        var again = ok(publish(get(plan)));
        var without = Plans.plan(List.of(Plans.RELEASE), List.of());
        var draft = ok(save(again, without));
        var publishing = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.publish(workspace, plan.id(), draft.revision(), admin));
        var whilePublished = CompletableFuture.supplyAsync(
                () -> statusOf(change(ada, plan.id(), "merged", OwnMilestoneStatus.DONE, 0)));
        publishing.commitAfter(whilePublished);
        assertThat(whilePublished.join()).isEqualTo(404);

        var leaving =
                HeldTransaction.holdIn(transactions, jdbc, () -> workspaceMembershipService.leave(workspace, ada));
        var whileLeaving = CompletableFuture.supplyAsync(
                () -> statusOf(change(ada, plan.id(), "release", OwnMilestoneStatus.DONE, 0)));
        leaving.commitAfter(whileLeaving);
        assertThat(whileLeaving.join()).isEqualTo(404);

        var last = get(plan);
        var deleting =
                HeldTransaction.holdIn(transactions, jdbc, () -> plans.delete(workspace, plan.id(), last.revision()));
        var whileDeleted = CompletableFuture.supplyAsync(
                () -> statusOf(change(bo, plan.id(), "release", OwnMilestoneStatus.DONE, 0)));
        deleting.commitAfter(whileDeleted);
        assertThat(whileDeleted.join()).isEqualTo(404);
        assertThat(owner.queryForList("SELECT account_id FROM mentoring_plan_person_milestone", Long.class))
                .isEmpty();
    }

    @Test
    void shouldLetAnAdminActOnlyAfterAChangeThatCameFirstAndLeaveOneRowForTwoAtOnce() throws Exception {
        var plan = published();
        var first = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ownPlans.setMilestone(workspace, plan.id(), "merged", ada, OwnMilestoneStatus.DONE, 0));
        var second = CompletableFuture.supplyAsync(
                () -> statusOf(change(ada, plan.id(), "merged", OwnMilestoneStatus.LEFT_OUT, 0)));
        first.commitAfter(second);
        assertThat(second.join()).isEqualTo(200);
        assertThat(ownRows(ada)).hasSize(1);
        assertThat(own(ada).getFirst().ownMilestones().getFirst().status()).isEqualTo(OwnMilestoneStatus.LEFT_OUT);

        var changing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ownPlans.setMilestone(workspace, plan.id(), "release", ada, OwnMilestoneStatus.DONE, 0));
        var deleting = CompletableFuture.supplyAsync(() -> statusOf(delete(plan, plan.revision())));
        changing.commitAfter(deleting);

        assertThat(deleting.join()).isEqualTo(204);
        assertThat(ownRows(ada)).as("the changes go with the plan").isEmpty();
    }

    @Test
    void shouldForgetWhoLeavesTheWorkspaceAndNotNameThemAgainWhenTheyComeBack() {
        long second = member(course, "Ivo Instructor", WorkspaceRole.ADMIN);
        var plan = ok(contact(ok(audience(create(PLAN), PlanAudience.NAMED_PEOPLE, ada, bo)), ada));
        plan = ok(publish(plan, second));
        milestone(ada, plan, "merged", OwnMilestoneStatus.DONE, 0);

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

        ok(audience(left, PlanAudience.NAMED_PEOPLE, ada, bo));
        assertThat(own(ada).getFirst().ownMilestones().getFirst().status())
                .as("a change counts again only when an admin names the person again")
                .isEqualTo(OwnMilestoneStatus.DONE);
    }

    @Test
    void shouldKeepNoNameOfAPersonWhoLeavesWhileAnAdminNamesThem() throws Exception {
        var plan = create(PLAN);
        var leaving =
                HeldTransaction.holdIn(transactions, jdbc, () -> workspaceMembershipService.leave(workspace, ada));
        var naming = CompletableFuture.supplyAsync(() -> statusOf(audience(plan, PlanAudience.NAMED_PEOPLE, ada)));
        leaving.commitAfter(naming);
        assertThat(naming.join()).isEqualTo(400);

        var namingBo = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.setContact(workspace, plan.id(), plan.revision(), bo));
        var boLeaves = CompletableFuture.runAsync(() -> workspaceMembershipService.leave(workspace, bo));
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

        var naming = CompletableFuture.supplyAsync(() -> ok(audience(plan, PlanAudience.NAMED_PEOPLE, first, second)));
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
            return PersonDataBundles.records(store, selection, scope);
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

        var second = CompletableFuture.supplyAsync(() -> problem(save(plan, named("Third release")), 409));
        first.commitAfter(second);

        assertThat(second.join().get("type")).asString().endsWith("changed-since-shown");
        assertThat(get(plan).draft()).isEqualTo(OTHER);
    }

    @Test
    void shouldNeverPublishADraftThatTheAdminDidNotSee() throws Exception {
        var plan = create(PLAN);
        var saving = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.saveDraft(workspace, plan.id(), plan.revision(), OTHER));

        var publishing = CompletableFuture.supplyAsync(() -> statusOf(publish(plan)));
        saving.commitAfter(publishing);

        assertThat(publishing.join()).isEqualTo(409);
        assertThat(get(plan).status()).isEqualTo(MentoringPlanStatus.DRAFT);

        var seen = get(plan);
        var publishingFirst = HeldTransaction.holdIn(
                transactions, jdbc, () -> plans.publish(workspace, plan.id(), seen.revision(), admin));
        var savingSecond = CompletableFuture.supplyAsync(() -> statusOf(save(seen, PLAN)));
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
        var ownChange = new Request(
                HttpMethod.PUT,
                "/mentoring-plans/" + plan.id() + "/milestones/merged",
                new SetOwnMilestoneRequestDTO(OwnMilestoneStatus.DONE, BigDecimal.ZERO));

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
        assertThat(statusOf(ask(ownChange.method(), outsider, ownChange.path(), ownChange.body())))
                .isEqualTo(404);
        assertThat(statusOf(send(
                        client.method(ownChange.method())
                                .uri("/workspaces/" + course.getWorkspaceSlug() + ownChange.path())
                                .headers(TestAuthUtils.withCsrf(csrf)),
                        ownChange.body())))
                .isEqualTo(401);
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

    private WebTestClient.ResponseSpec change(
            long account, UUID plan, String milestone, OwnMilestoneStatus status, int daysLater) {
        return ask(
                HttpMethod.PUT,
                account,
                "/mentoring-plans/" + plan + "/milestones/" + milestone,
                new SetOwnMilestoneRequestDTO(status, BigDecimal.valueOf(daysLater)));
    }

    /** Changes the milestone and gives it as the answer shows it, which is what the next read shows. */
    private OwnMilestoneDTO milestone(
            long account, MentoringPlanDTO plan, String milestone, OwnMilestoneStatus status, int daysLater) {
        var answer = body(
                change(account, plan.id(), milestone, status, daysLater)
                        .expectStatus()
                        .isOk(),
                OwnMentoringPlanDTO.class);
        assertThat(own(account)).contains(answer);
        return answer.ownMilestones().stream()
                .filter(own -> own.milestone().equals(milestone))
                .findFirst()
                .orElseThrow();
    }

    private static OwnMilestoneDTO unchanged(String milestone, LocalDate date) {
        return new OwnMilestoneDTO(milestone, date, date, 0, OwnMilestoneStatus.OPEN, null);
    }

    /** The milestones that the person changed, in every workspace. */
    private List<@Nullable String> ownRows(long account) {
        return owner.queryForList(
                "SELECT milestone FROM mentoring_plan_person_milestone WHERE account_id = ?", String.class, account);
    }

    private <T> T asOwner(long account, Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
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
