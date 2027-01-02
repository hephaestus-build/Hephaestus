package de.tum.cit.aet.hephaestus.plans;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** What admins do with a Program, and what its people see of it (ADR 0196). */
class ProgramRoutesIntegrationTest extends AbstractProgramIntegrationTest {
    /** Ten days after the program begins for a person. */
    private static final JsonNode SETTLED =
            json("{\"key\":\"settled\",\"name\":\"First week done\",\"dueAfterDays\":10}");

    /** Where each message, task or event for a person starts. */
    private static final List<String> WAYS_OUT = List.of("agent_action", "event_publication");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private List<DataOwner> dataOwners;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private TextErasure textErasure;

    @Autowired
    private PeopleRegistry registry;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private record Request(
            HttpMethod method, String path, @Nullable Object body) {}

    @Test
    void shouldKeepADraftWithProblemsAndPublishItOnlyWithoutThem() {
        var unfinished = json("{\"name\":\"First release\"}");
        var program = create(unfinished);

        assertThat(program.path("status").asString()).isEqualTo("DRAFT");
        assertThat(program.path("draft")).isEqualTo(unfinished);
        assertThat(elements(program.path("problems"))).isNotEmpty();
        assertThat(preview(program).path("problems")).isEqualTo(program.path("problems"));
        assertThat(elements(preview(program).path("timelines"))).isEmpty();
        publish(program).expectStatus().isBadRequest().expectBody(Void.class);

        var saved = ok(save(program, PROGRAM));
        assertThat(elements(saved.path("problems"))).isEmpty();
        assertThat(revision(preview(saved))).isEqualTo(revision(saved));
        assertThat(elements(preview(saved).path("timelines")))
                .as("one for each invented person")
                .hasSize(4);
        assertThat(own(ada)).as("nobody but admins knows of a draft").isEmpty();

        var published = ok(publish(saved));
        assertThat(published.path("status").asString()).isEqualTo("PUBLISHED");
        assertThat(published.path("publishedVersion").intValue()).isEqualTo(1);
        assertThat(published.path("publishedBy")).isEqualTo(person(admin, "Ina Instructor"));
        assertThat(published.path("unpublishedChanges").booleanValue()).isFalse();
        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(seen.path("program")).isEqualTo(PROGRAM));

        // The names of both kinds of moment, as the generated clients send and read them.
        var moments = List.of(
                Map.of("type", "AROUND_STEP", "key", "before-merged"), Map.of("type", "WEEKLY", "key", "monday"));
        ask(
                        HttpMethod.PUT,
                        admin,
                        at(published, "/draft"),
                        Map.of("revision", revision(published), "draft", Map.of("moments", moments)))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ask(HttpMethod.GET, admin, at(published, ""), null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.draft.moments[*].type")
                .isEqualTo(List.of("AROUND_STEP", "WEEKLY"));
    }

    @Test
    void shouldKeepWhatPeopleSeeUntilTheNextPublishAndNeverChangeAnOldVersion() {
        var published = published();
        var first = version(published, 1);

        var edited = ok(save(published, OTHER));

        assertThat(edited.path("unpublishedChanges").booleanValue()).isTrue();
        assertThat(own(ada)).extracting(seen -> seen.path("program")).containsExactly(PROGRAM);

        var again = ok(publish(edited));

        assertThat(again.path("publishedVersion").intValue()).isEqualTo(2);
        assertThat(own(ada)).extracting(seen -> seen.path("program")).containsExactly(OTHER);
        assertThat(version(again, 1)).isEqualTo(first);
        assertThat(first.path("program")).isEqualTo(PROGRAM);
        assertThat(versions(again))
                .extracting(version -> version.path("number").intValue())
                .containsExactly(2, 1);
        ask(HttpMethod.GET, admin, at(again, "/versions/3"), null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldHideAWithdrawnProgramAndShowTheSameVersionAgain() {
        var published = published();

        var withdrawn = ok(status(published, "WITHDRAWN"));

        assertThat(withdrawn.path("status").asString()).isEqualTo("WITHDRAWN");
        assertThat(withdrawn.has("publishedVersion")).isFalse();
        assertThat(own(ada)).isEmpty();
        assertThat(refusal(ask(HttpMethod.GET, ada, "/plans/programs/" + id(published), null)))
                .isEqualTo(refusal(ask(HttpMethod.GET, ada, "/plans/programs/" + UUID.randomUUID(), null)));

        var again = ok(publish(withdrawn));

        assertThat(again.path("publishedVersion").intValue()).isEqualTo(1);
        assertThat(versions(again)).hasSize(1);
        assertThat(own(ada)).hasSize(1);
    }

    @Test
    void shouldLeaveTheProgramAsItIsWhenARequestChangesNothing() {
        var published = published();

        for (var same : List.of(
                ok(save(published, PROGRAM)),
                ok(publish(published)),
                ok(audience(published, "WORKSPACE")),
                ok(noContact(published)))) {
            assertThat(same).isEqualTo(published);
        }
        var controller = ClassUtils.getUserClass(Objects.requireNonNull(context.getType("programController")));
        for (String handler :
                List.of("saveProgramDraft", "setProgramStatus", "setProgramAudience", "removeProgramContact")) {
            AuditedRequestCheck.acceptUnchanged(controller, handler);
        }
    }

    @Test
    void shouldContactNobodyWhenAdminsPublishNamePeopleWithdrawAndDelete() {
        var before = waysOut();

        var program = ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada, bo));
        program = ok(publish(ok(contact(program, cy))));
        program = ok(publish(ok(save(program, OTHER))));
        program = ok(status(ok(noContact(program)), "WITHDRAWN"));
        delete(program).expectStatus().isNoContent().expectBody(Void.class);

        // Only new rows count: a listener of the setup can still finish and take its own event away.
        assertThat(waysOut()).isSubsetOf(before);
    }

    @Test
    void shouldHideWhoElseTheProgramIsFor() {
        var alone = ok(publish(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada))));
        String withoutBo = text(ask(HttpMethod.GET, ada, "/plans/programs", null));

        ok(audience(alone, "NAMED_PEOPLE", ada, bo));

        assertThat(text(ask(HttpMethod.GET, ada, "/plans/programs", null))).isEqualTo(withoutBo);
        assertThat(text(ask(HttpMethod.GET, ada, "/plans/programs/" + id(alone), null)))
                .doesNotContain("Bo Hidden", "Ina Instructor", "NAMED_PEOPLE");

        // To a member whom the program does not name, it is like a program that nobody ever made.
        assertThat(own(cy)).isEmpty();
        assertThat(refusal(ask(HttpMethod.GET, cy, "/plans/programs/" + id(alone), null)))
                .isEqualTo(refusal(ask(HttpMethod.GET, cy, "/plans/programs/" + UUID.randomUUID(), null)));
        for (UUID any : List.of(id(alone), UUID.randomUUID())) {
            ask(HttpMethod.DELETE, cy, "/plans/programs/" + any + "/contact", null)
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldShowAProgramForNamedPeopleInTheSameShapeAndOrderAsOneForEverybody() {
        var early = with(named("Warm up"), "startsOn", "2026-12-28");
        ok(publish(create(PROGRAM)));
        ok(publish(ok(audience(create(early), "NAMED_PEOPLE", ada))));

        var seen = own(ada);

        assertThat(seen)
                .extracting(own -> own.path("program").path("name").asString())
                .containsExactly("Warm up", "First release");
        assertThat(seen.getFirst().propertyNames())
                .containsExactlyInAnyOrderElementsOf(seen.getLast().propertyNames());
    }

    @Test
    void shouldLetTheContactTakeTheirNameOffForEveryReader() {
        var program = ok(publish(ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada)), bo))));
        assertThat(own(ada)).singleElement().satisfies(seen -> {
            assertThat(seen.path("contactName").asString()).isEqualTo("Bo Hidden");
            assertThat(seen.path("youAreContact").booleanValue()).isFalse();
        });
        assertThat(own(bo))
                .singleElement()
                .satisfies(seen ->
                        assertThat(seen.path("youAreContact").booleanValue()).isTrue());

        assertThat(own(cy)).as("a contact opens the program for nobody else").isEmpty();
        ask(HttpMethod.DELETE, ada, "/plans/programs/" + id(program) + "/contact", null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(get(program))
                .as("nobody takes off the name of another person")
                .isEqualTo(program);

        for (int time = 0; time < 2; time++) {
            ask(HttpMethod.DELETE, bo, "/plans/programs/" + id(program) + "/contact", null)
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
        }

        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(seen.has("contactName")).isFalse());
        assertThat(own(bo)).as("the program is not for Bo").isEmpty();
        assertThat(get(program).has("contact")).isFalse();
        assertThat(rows("CONTACT")).isEmpty();
        // An admin who still sees the name must look again before a change can bring it back.
        save(program, OTHER).expectStatus().isEqualTo(409).expectBody(Void.class);
    }

    @Test
    void shouldTakeTheContactOffOnlyWhenTheAdminSaysSo() {
        var program = ok(contact(create(PROGRAM), bo));

        for (String body : List.of(
                "{\"revision\":" + revision(program) + "}",
                "{\"revision\":" + revision(program) + ",\"accountId\":null}")) {
            ask(HttpMethod.PUT, admin, at(program, "/contact"), body)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        assertThat(get(program)).isEqualTo(program);

        var without = ok(noContact(program));

        assertThat(without.has("contact")).isFalse();
        assertThat(rows("CONTACT")).isEmpty();
        noContact(program).expectStatus().isEqualTo(409).expectBody(Void.class);
    }

    @Test
    void shouldShowAContactNothingOfAProgramThatIsNotPublished() {
        var program = ok(contact(create(PROGRAM), bo));

        assertThat(own(bo)).isEmpty();
        assertThat(refusal(ask(HttpMethod.GET, bo, "/plans/programs/" + id(program), null)))
                .isEqualTo(refusal(ask(HttpMethod.GET, bo, "/plans/programs/" + UUID.randomUUID(), null)));
    }

    @Test
    void shouldCountTheDaysOfAMemberFromTheDayTheyJoinedInTheTimeZoneOfTheProgram() {
        ok(publish(create(withSteps(stepOfProgram(0), SETTLED))));
        // 23:30 in UTC is the next day in Berlin.
        fixtureRows.update(
                "UPDATE membership SET joined_at = TIMESTAMPTZ '2027-01-04 23:30:00Z' WHERE workspace_id = ? AND account_id = ?",
                workspace,
                ada);

        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(elements(seen.path("ownSteps")))
                        .containsExactly(unchanged("merged", "2027-01-15"), unchanged("settled", "2027-01-15")));
    }

    @Test
    void shouldCountTheDaysOfAPersonFromTheDayAnAdminAddedThem() {
        var program = ok(audience(create(withSteps(stepOfProgram(0), SETTLED)), "NAMED_PEOPLE", ada));
        ok(publish(program));
        fixtureRows.update(
                "UPDATE membership SET joined_at = TIMESTAMPTZ '2026-10-01 08:00:00Z' WHERE workspace_id = ? AND account_id = ?",
                workspace,
                ada);
        owner.update(
                "UPDATE plan_program_person SET created_at = TIMESTAMPTZ '2027-01-19 08:00:00Z' WHERE program_id = ? AND account_id = ?",
                id(program),
                ada);

        assertThat(own(ada))
                .singleElement()
                .satisfies(seen -> assertThat(elements(seen.path("ownSteps")))
                        .containsExactly(unchanged("merged", "2027-01-15"), unchanged("settled", "2027-01-29")));
    }

    @Test
    void shouldNotPublishAnotherMeaningForAStepThatAPersonIsDoneWith() {
        var program = published();
        step(ada, program, "merged", "DONE", 0);
        var other = with(stepOfProgram(0), "name", "First test written");

        var renamed = ok(save(program, withSteps(other, stepOfProgram(1))));

        assertThat(elements(renamed.path("problems")))
                .extracting(problem -> problem.path("field").asString())
                .containsExactly("steps[0].name");
        assertThat(problem(publish(renamed), 400).get("detail")).asString().contains("First change merged");
        assertThat(own(ada)).extracting(seen -> seen.path("program")).containsExactly(PROGRAM);
    }

    /** An admin can quote a person or mention them, and a published version otherwise never changes. */
    @Test
    void shouldTakeTheWordsOfAnErasedPersonOutOfTheDraftAndEveryVersion() {
        var quoting = helpedBy("@ada-l");
        var program = ok(publish(create(quoting)));
        step(bo, program, "merged", "DONE", 0);
        var next = ok(save(program, with(quoting, "name", "Again with @ada-l")));
        var untouched = published();

        textErasure.erase(UUID.randomUUID(), new PersonScope(ada, List.of(), List.of(), List.of("ada-l")));

        assertThat(version(program, 1).path("program")).as("only the words go").isEqualTo(helpedBy("[erased]"));
        var after = get(program);
        assertThat(after.path("draft").path("name").asString()).isEqualTo("Again with [erased]");
        assertThat(elements(after.path("problems")))
                .as("the step has the same name as in the version")
                .isEmpty();
        save(next, quoting).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(own(bo).stream().filter(seen -> id(seen).equals(id(program))))
                .singleElement()
                .satisfies(seen -> assertThat(
                                seen.path("ownSteps").path(0).path("status").asString())
                        .isEqualTo("DONE"));
        assertThat(get(untouched)).isEqualTo(untouched);
    }

    @Test
    void shouldLetAPersonChangeAStepAndTakeEachChangeBack() {
        var program = published();
        var before = own(ada);

        var done = step(ada, program, "merged", "DONE", 0);
        assertThat(done.path("status").asString()).isEqualTo("DONE");
        assertThat(done.has("doneAt")).isTrue();
        assertThat(step(ada, program, "merged", "DONE", 0))
                .as("a repeat keeps the time")
                .isEqualTo(done);
        var moved = step(ada, program, "merged", "DONE", 3);
        assertThat(moved.path("doneAt")).as("later days keep the time too").isEqualTo(done.path("doneAt"));
        assertThat(moved.path("dueOn").asString()).isEqualTo("2027-01-18");
        assertThat(ownRows(ada)).as("one row for one step").hasSize(1);

        assertThat(step(ada, program, "merged", "OPEN", 3))
                .isEqualTo(openStep("merged", "2027-01-15", "2027-01-18", 3));
        var doneAgain = step(ada, program, "merged", "DONE", 0);
        var leftOut = step(ada, program, "merged", "DONE", true, 0);
        assertThat(leftOut.path("leftOut").booleanValue()).isTrue();
        assertThat(leftOut.path("dueOn")).isEqualTo(leftOut.path("originallyDueOn"));
        assertThat(step(ada, program, "merged", "DONE", 0))
                .as("a step that comes back is as done as it was before")
                .isEqualTo(doneAgain);
        step(ada, program, "merged", "OPEN", true, 0);

        for (int time = 0; time < 2; time++) step(ada, program, "merged", "OPEN", 0);
        assertThat(own(ada)).isEqualTo(before);
        assertThat(ownRows(ada)).as("a step as in the program keeps no row").isEmpty();
    }

    @Test
    void shouldShowTheChangesOfAPersonToNobodyElse() {
        var program = ok(publish(ok(contact(create(PROGRAM), cy))));
        List<String> staffReads = List.of(
                "/admin/plans/programs",
                at(program, ""),
                at(program, "/preview"),
                at(program, "/versions"),
                at(program, "/versions/1"));
        var staffBefore = staffReads.stream()
                .map(path -> text(ask(HttpMethod.GET, admin, path, null)))
                .toList();
        var boBefore = own(bo);
        var cyBefore = own(cy);
        var auditBefore = owner.queryForList("SELECT id FROM config_audit_event ORDER BY id", Long.class);
        var waysOutBefore = waysOut();

        step(ada, program, "merged", "DONE", 3);
        step(ada, program, "release", "OPEN", true, 0);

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
        var program = published();
        step(ada, program, "merged", "DONE", 0);
        String all = "SELECT account_id FROM plan_step";

        assertThat(asOwner(ada, () -> fixtureRows.queryForList(all, Long.class)))
                .containsExactly(ada);
        assertThat(asOwner(bo, () -> fixtureRows.queryForList(all, Long.class))).isEmpty();
        assertThat(fixtureRows.queryForList(all, Long.class))
                .as("nobody is bound")
                .isEmpty();
        assertThat(asOwner(bo, () -> fixtureRows.update("UPDATE plan_step SET days_later = 1")))
                .isZero();
        assertThatThrownBy(() -> asOwner(
                        bo,
                        () -> fixtureRows.update(
                                "INSERT INTO plan_step"
                                        + " (id, account_id, program_id, step_key, workspace_id, days_later, left_out)"
                                        + " VALUES (gen_random_uuid(), ?, ?, 'release', ?, 3, false)",
                                ada,
                                id(program),
                                workspace)))
                .rootCause()
                .hasMessageContaining("row-level security");
        String seen = "SELECT program_id FROM own_programs(?, NULL)";
        assertThat(fixtureRows.queryForList(seen, UUID.class, workspace))
                .as("nobody is bound")
                .isEmpty();
        long outsider = id(persistAccount("Oz Outsider"));
        assertThat(asOwner(outsider, () -> fixtureRows.queryForList(seen, UUID.class, workspace)))
                .as("no member")
                .isEmpty();
    }

    @Test
    void shouldMoveThePersonsDateAlongWhenTheDateOfTheProgramMoves() {
        var program = published();
        assertThat(step(ada, program, "merged", "OPEN", 3).path("dueOn").asString())
                .isEqualTo("2027-01-18");
        var moved = with(stepOfProgram(0), "dueOn", "2027-01-20");

        ok(publish(ok(save(program, withSteps(moved, stepOfProgram(1))))));

        assertThat(ownSteps(ada).getFirst()).isEqualTo(openStep("merged", "2027-01-20", "2027-01-23", 3));
        assertThat(step(ada, program, "release", "OPEN", 365).path("dueOn").asString())
                .as("a person can need longer than the program")
                .isEqualTo("2028-02-05");
    }

    @Test
    void shouldKeepAChangeWithoutEffectWhileTheNewVersionLeavesItsStepOut() {
        var program = published();
        step(ada, program, "merged", "DONE", 0);
        step(ada, program, "release", "OPEN", 5);
        var before = ownSteps(ada);

        var without = ok(publish(ok(save(program, withSteps(stepOfProgram(1))))));

        assertThat(ownSteps(ada)).containsExactly(before.getLast());
        assertThat(problem(change(ada, id(program), "merged", "OPEN", 0), 404).get("detail"))
                .isEqualTo("This program has no such step.");

        ok(publish(ok(save(without, PROGRAM))));

        assertThat(ownSteps(ada)).isEqualTo(before);
    }

    /** What the member may not see answers like a program that nobody ever made. The person to ask may change it too. */
    @Test
    void shouldTakeAChangeOnlyForAPublishedProgramThatThePersonSees() {
        var program = ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada)), bo));
        var absent = problem(change(ada, UUID.randomUUID(), "merged", "DONE", 0), 404);
        assertThat(problem(change(ada, id(program), "merged", "DONE", 0), 404))
                .as("a draft")
                .isEqualTo(absent);

        program = ok(publish(program));
        assertThat(problem(change(cy, id(program), "merged", "DONE", 0), 404))
                .as("a program for others")
                .isEqualTo(absent);
        var other = workspace("other");
        workspaceMembershipService.createMembership(other, ada, WorkspaceRole.MEMBER);
        assertThat(problem(change(other, ada, id(program), "merged", "DONE", false, 0), 404))
                .as("a program of another workspace")
                .isEqualTo(absent);
        assertThat(step(ada, program, "merged", "DONE", 0).path("status").asString())
                .isEqualTo("DONE");
        assertThat(step(bo, program, "merged", "DONE", 0).path("status").asString())
                .isEqualTo("DONE");

        ok(status(program, "WITHDRAWN"));
        assertThat(problem(change(ada, id(program), "merged", "OPEN", 0), 404))
                .as("a withdrawn program")
                .isEqualTo(absent);
        assertThat(ownRows(ada)).as("the change waits for the program").hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"status\":\"DONE\",\"daysLater\":0}",
                "{\"status\":\"DONE\",\"leftOut\":false}",
                "{\"leftOut\":false,\"daysLater\":3}",
                "{\"status\":\"FINISHED\",\"leftOut\":false,\"daysLater\":0}",
                "{\"status\":\"OPEN\",\"leftOut\":false,\"daysLater\":-1}",
                "{\"status\":\"OPEN\",\"leftOut\":false,\"daysLater\":366}",
                "{\"status\":\"OPEN\",\"leftOut\":false,\"daysLater\":0.5}",
                "{\"status\":\"OPEN\",\"leftOut\":false,\"daysLater\":99999999999}"
            })
    void shouldRefuseAChangeThatSaysTooLittleOrTooMuch(String body) {
        var program = published();

        ask(HttpMethod.PUT, ada, "/plans/programs/" + id(program) + "/steps/merged", body)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(ownRows(ada)).isEmpty();
    }

    @Test
    void shouldKeepTheChangesOfAPersonWhoLeavesAndCountThemAgainWhenTheyComeBack() {
        var program = published();
        step(ada, program, "merged", "DONE", 0);
        var before = own(ada);

        workspaceMembershipService.leave(workspace, ada);

        change(ada, id(program), "merged", "OPEN", 0)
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
        var there = ok(status(other, otherAdmin, create(other, otherAdmin, PROGRAM), "PUBLISHED"));
        var done = step(ada, here, "merged", "DONE", 3);
        ok(change(other, ada, id(there), "release", "OPEN", true, 0));
        step(bo, here, "merged", "OPEN", true, 0);
        workspaceMembershipService.leave(id(other), ada);

        var file = asOwner(ada, () -> plans().export(new DataOwner.Current(ada)));
        assertThat(file)
                .filteredOn(section -> section.name().equals(PortableField.PLAN_STEPS.key()))
                .singleElement()
                .extracting(section -> elements(section.value()), InstanceOfAssertFactories.list(JsonNode.class))
                .containsExactlyInAnyOrder(
                        exported(course, here, "merged", 3, false, done.path("doneAt")),
                        exported(other, there, "release", 0, true, null));
        personData.eraseForAccount(ada);

        assertThat(ownRows(ada)).isEmpty();
        assertThat(ownRows(bo)).hasSize(1);
    }

    @Test
    void shouldRefuseTheChangeOfAPersonWhoseErasureCameFirst() throws Exception {
        var program = published();
        var erasing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update(
                        "UPDATE account SET status = 'DELETING', deleted_at = CURRENT_TIMESTAMP WHERE id = ?", ada));

        var changing = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> problem(change(ada, id(program), "merged", "DONE", 0), 403)));
        erasing.commitAfter(changing);

        assertThat(changing.join().get("detail")).isEqualTo("Your account cannot change a program now.");
        assertThat(ownRows(ada)).isEmpty();
    }

    @Test
    void shouldForgetWhoLeavesTheWorkspaceAndNotNameThemAgainWhenTheyComeBack() {
        long second = member(course, "Ivo Instructor", WorkspaceRole.ADMIN);
        var program = ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada, bo)), ada));
        program = ok(status(course, second, program, "PUBLISHED"));
        step(ada, program, "merged", "DONE", 0);

        workspaceMembershipService.leave(workspace, ada);
        workspaceMembershipService.leave(workspace, second);

        var left = get(program);
        assertThat(elements(left.path("people"))).containsExactly(person(bo, "Bo Hidden"));
        assertThat(left.has("contact")).isFalse();
        assertThat(left.path("publishedBy"))
                .as("who published is a fact, and goes with the erasure of the person")
                .isEqualTo(person(second, "Ivo Instructor"));
        workspaceMembershipService.createMembership(course, ada, WorkspaceRole.MEMBER);
        assertThat(own(ada)).isEmpty();
        assertThat(rows("AUDIENCE")).containsExactly(bo);

        ok(audience(left, "NAMED_PEOPLE", ada, bo));
        assertThat(ownSteps(ada).getFirst().path("status").asString())
                .as("a change counts again only when an admin names the person again")
                .isEqualTo("DONE");
    }

    @Test
    void shouldForgetAPersonInTheTransactionThatEndsTheMembershipWhoeverEndsIt(
            @Autowired ProviderSyncLocks locks, @Autowired ProviderMembers providerMembers) {
        var listed = persistUserWithAccount("listed-" + UUID.randomUUID());
        long provided = Objects.requireNonNull(listed.getId());
        ProviderSyncs.grant(transactions, locks, providerMembers, course, provided, ProviderMembers.Role.MEMBER);
        Map<Long, Runnable> ends = Map.of(
                ada,
                () -> workspaceMembershipService.leave(workspace, ada),
                accountId(listed),
                () -> ProviderSyncs.grant(transactions, locks, providerMembers, course, provided, null));

        ends.forEach((leaving, end) -> {
            ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", leaving, bo)), leaving));
            transactions.executeWithoutResult(status -> {
                end.run();
                owners.ofWorkspaceJob(workspace);
                assertThat(jdbc.queryForList(
                                "SELECT account_id FROM plan_program_person WHERE workspace_id = ?",
                                Long.class,
                                workspace))
                        .as("the same transaction forgets the person")
                        .containsOnly(bo);
                status.setRollbackOnly();
            });
            assertThat(rows("AUDIENCE")).as("the membership did not end").contains(leaving);
            assertThat(rows("CONTACT")).as("the membership did not end").containsExactly(leaving);

            end.run();

            assertThat(rows("AUDIENCE")).containsOnly(bo);
            assertThat(rows("CONTACT")).isEmpty();
        });
    }

    /**
     * An erasure takes the key of its person and then locks account rows, also the row of the admin who authorized it.
     * A program that names both must not hold a row while it waits for the key.
     */
    @Test
    void shouldLockNoAccountWhileItWaitsForAPersonWhomAnErasureHolds() throws Exception {
        var program = create(PROGRAM);
        long first = unclaimed("Abe Author", "7001");
        var erased = identity("7002");
        long second = unclaimed("Bea Builder", "7002");
        assertThat(first).isLessThan(second);
        var erasing = HeldTransaction.holdIn(transactions, jdbc, () -> removals.holdForErasure(List.of(erased)));

        var naming = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> ok(audience(program, "NAMED_PEOPLE", first, second))));
        erasing.commitAfter(naming, () -> {
            assertThat(erasing.blockedStatements()).as("the naming waits").hasSize(1);
            assertThat(owner.queryForList(
                            "SELECT id FROM account WHERE id IN (?, ?) ORDER BY id FOR NO KEY UPDATE SKIP LOCKED",
                            Long.class,
                            first,
                            second))
                    .containsExactly(first, second);
        });

        assertThat(elements(naming.join().path("people")))
                .containsExactly(person(first, "Abe Author"), person(second, "Bea Builder"));
    }

    @Test
    void shouldExportOnlyThePersonsPartAndForgetThePersonInEveryWorkspace() {
        var other = workspace("other");
        long otherAdmin = member(other, "Otto Other", WorkspaceRole.ADMIN);
        workspaceMembershipService.createMembership(other, admin, WorkspaceRole.MEMBER);
        var here = ok(publish(ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada, admin)), bo))));
        var there = ok(contact(other, otherAdmin, create(other, otherAdmin, PROGRAM), admin));

        var store = store("plan_program_person");
        var scope = new PersonScope(admin, List.of(), List.of());
        List<JsonNode> exported = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(admin);
            var selection = store.select(scope);
            assertThat(selection.rows()).hasSize(5);
            return PersonDataBundles.records(store, selection, scope);
        }));

        assertThat(exported)
                .extracting(row -> row.path("program_id").asString() + " "
                        + row.path("role").asString() + " " + row.path("version"))
                .containsExactlyInAnyOrder(
                        id(here) + " AUDIENCE null",
                        id(here) + " PUBLISHER null",
                        id(here) + " AUTHOR null",
                        id(here) + " AUTHOR 1",
                        id(there) + " CONTACT null");
        assertThat(exported)
                .allSatisfy(row -> assertThat(row.propertyNames())
                        .containsExactlyInAnyOrder("program_id", "role", "version", "workspace_id", "created_at"));

        personData.eraseForAccount(admin);

        assertThat(owner.queryForList("SELECT role FROM plan_program_person WHERE account_id = ?", String.class, admin))
                .isEmpty();
        assertThat(rows("AUDIENCE")).containsExactly(ada);
        assertThat(rows("CONTACT")).containsExactly(bo);
        assertThat(own(ada)).as("the program itself stays").hasSize(1);
        assertThat(asOwner(admin, () -> store.select(scope).rows()))
                .as("no draft and no version names its author")
                .isEmpty();
        assertThat(owner.queryForList(
                        "SELECT actor_account_id FROM config_audit_event WHERE entity_type = 'PROGRAM' AND entity_id = ?",
                        Long.class,
                        id(here).toString()))
                .isNotEmpty()
                .containsOnlyNulls();
    }

    @Test
    void shouldAuditEachChangeByAnAdminWithoutSayingWhomTheProgramNames() {
        var program = ok(publish(ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada, bo)), cy))));
        program = ok(status(program, "WITHDRAWN"));
        delete(program).expectStatus().isNoContent().expectBody(Void.class);

        var entries = fixtureRows.queryForList(
                "SELECT action, actor_account_id, concat_ws(' ', old_value, new_value) AS said FROM config_audit_event"
                        + " WHERE entity_type = 'PROGRAM' AND entity_id = ? AND workspace_id = ? ORDER BY id",
                id(program).toString(),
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
        var program = create(PROGRAM);

        assertThat(problem(audience(program, "NAMED_PEOPLE", outsider), 400))
                .isEqualTo(problem(audience(program, "NAMED_PEOPLE", 999_999_999_999L), 400));
        assertThat(problem(contact(program, outsider), 400))
                .isEqualTo(problem(contact(program, 999_999_999_999L), 400))
                .as("a contact who never signed in cannot take their name off")
                .isEqualTo(problem(contact(program, invited), 400));

        assertThat(elements(ok(audience(program, "NAMED_PEOPLE", invited)).path("people")))
                .containsExactly(person(invited, "Uma Unclaimed"));
    }

    @Test
    void shouldRefuseAPublishedProgramForNobody() {
        var program = ok(audience(create(PROGRAM), "NAMED_PEOPLE"));
        assertThat(problem(publish(program), 400).get("detail")).asString().contains("names nobody");

        var published = ok(publish(ok(audience(program, "NAMED_PEOPLE", ada))));

        audience(published, "NAMED_PEOPLE").expectStatus().isBadRequest().expectBody(Void.class);
        audience(published, "WORKSPACE", ada).expectStatus().isBadRequest().expectBody(Void.class);
        status(published, "DRAFT").expectStatus().isBadRequest().expectBody(Void.class);
        assertThat(get(published)).isEqualTo(published);
        assertThat(elements(ok(audience(published, "WORKSPACE")).path("people")))
                .isEmpty();
        assertThat(own(cy)).hasSize(1);
    }

    @Test
    void shouldDeleteTheProgramThatTheAdminSawWithItsVersionsAndNames() {
        var seen = ok(publish(ok(contact(ok(audience(create(PROGRAM), "NAMED_PEOPLE", ada)), bo))));
        var changed = ok(save(seen, OTHER));

        delete(seen).expectStatus().isEqualTo(409).expectBody(Void.class);
        delete(changed).expectStatus().isNoContent().expectBody(Void.class);

        ask(HttpMethod.GET, admin, at(seen, ""), null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(own(ada)).isEmpty();
        for (String table : List.of("plan_program", "plan_program_version", "plan_program_person")) {
            assertThat(owner.queryForObject("SELECT count(*) FROM " + table, Long.class))
                    .as(table)
                    .isZero();
        }
    }

    @Test
    void shouldGiveNothingToAMemberAnotherWorkspaceOrASignedOutCaller() {
        var program = published();
        long outsider = member(workspace("other"), "Otto Other", WorkspaceRole.ADMIN);
        String csrf = TestAuthUtils.fetchCsrfToken(client);
        long revision = revision(program);
        var requests = List.of(
                new Request(HttpMethod.GET, "/admin/plans/programs", null),
                new Request(HttpMethod.GET, at(program, ""), null),
                new Request(HttpMethod.GET, at(program, "/preview"), null),
                new Request(HttpMethod.GET, at(program, "/versions"), null),
                new Request(HttpMethod.GET, at(program, "/versions/1"), null),
                new Request(HttpMethod.POST, "/admin/plans/programs", Map.of("draft", PROGRAM)),
                new Request(HttpMethod.PUT, at(program, "/draft"), Map.of("revision", revision, "draft", OTHER)),
                new Request(
                        HttpMethod.PUT,
                        at(program, "/audience"),
                        Map.of(
                                "revision",
                                revision,
                                "audience",
                                "NAMED_PEOPLE",
                                "accountIds",
                                List.of(Long.toString(ada)))),
                new Request(
                        HttpMethod.PUT,
                        at(program, "/contact"),
                        Map.of("revision", revision, "accountId", Long.toString(ada))),
                new Request(
                        HttpMethod.PATCH, at(program, "/status"), Map.of("revision", revision, "status", "WITHDRAWN")),
                new Request(HttpMethod.DELETE, at(program, "/contact?revision=" + revision), null),
                new Request(HttpMethod.DELETE, at(program, "?revision=" + revision), null));
        var ownChange = new Request(
                HttpMethod.PUT,
                "/plans/programs/" + id(program) + "/steps/merged",
                Map.of("status", "DONE", "leftOut", false, "daysLater", 0));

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
        assertThat(get(program)).isEqualTo(program);
        assertThat(statusOf(ask(ownChange.method(), outsider, ownChange.path(), ownChange.body())))
                .isEqualTo(404);
        assertThat(statusOf(send(
                        client.method(ownChange.method())
                                .uri("/workspaces/" + course.getWorkspaceSlug() + ownChange.path())
                                .headers(TestAuthUtils.withCsrf(csrf)),
                        ownChange.body())))
                .isEqualTo(401);
        ask(HttpMethod.GET, outsider, "/plans/programs", null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /**
     * The admin of one workspace gets nothing with the ID of a program of another one. The program counts before the person: the
     * answer is the same when the person is no member either.
     */
    @Test
    void shouldNotFindTheProgramOfAnotherWorkspace() {
        var program = published();
        var other = workspace("other");
        long otherAdmin = member(other, "Otto Other", WorkspaceRole.ADMIN);

        for (UUID any : List.of(id(program), UUID.randomUUID())) {
            ask(HttpMethod.GET, otherAdmin, other, "/admin/plans/programs/" + any, null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.DELETE,
                            otherAdmin,
                            other,
                            "/admin/plans/programs/" + any + "?revision=" + revision(program),
                            null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.DELETE,
                            otherAdmin,
                            other,
                            "/admin/plans/programs/" + any + "/contact?revision=" + revision(program),
                            null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.PUT,
                            otherAdmin,
                            other,
                            "/admin/plans/programs/" + any + "/audience",
                            Map.of(
                                    "revision",
                                    revision(program),
                                    "audience",
                                    "NAMED_PEOPLE",
                                    "accountIds",
                                    List.of(Long.toString(ada))))
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            ask(
                            HttpMethod.PUT,
                            otherAdmin,
                            other,
                            "/admin/plans/programs/" + any + "/contact",
                            Map.of("revision", revision(program), "accountId", Long.toString(ada)))
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        assertThat(elements(ok(ask(HttpMethod.GET, otherAdmin, other, "/plans/programs", null))))
                .isEmpty();
        assertThat(get(program)).isEqualTo(program);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"draft\":null}",
                "{\"draft\":{\"audience\":\"WORKSPACE\"}}",
                "{\"draft\":{\"startsOn\":\"someday\"}}",
                "{\"draft\":{\"name\":\"a\\u0000b\"}}",
                "{\"draft\":{\"steps\":[{\"dueAfterDays\":1e400}]}}"
            })
    void shouldRefuseADraftThatTheProgramCannotHold(String body) {
        ask(HttpMethod.POST, admin, "/admin/plans/programs", body)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseADraftThatIsTooLongAndAChangeWithoutARevision() {
        var program = create(PROGRAM);

        save(program, named("n".repeat(100_000))).expectStatus().isBadRequest().expectBody(Void.class);
        ask(HttpMethod.PUT, admin, at(program, "/draft"), Map.of("draft", PROGRAM))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(get(program)).isEqualTo(program);
    }

    /** A program that names somebody in its name, in a step and in the help of a moment. */
    private static JsonNode helpedBy(String who) {
        var step = with(stepOfProgram(0), "name", "Merge like " + who);
        var moment = with(PROGRAM.path("moments").path(0), "help", "Do it as " + who + " does.");
        var program = with(withMoments(withSteps(step), moment), "name", "As " + who + " showed us");
        return with(program, "purpose", "Ask Ada first.");
    }

    private JsonNode version(JsonNode program, int number) {
        return ok(ask(HttpMethod.GET, admin, at(program, "/versions/" + number), null));
    }

    private List<JsonNode> versions(JsonNode program) {
        return elements(ok(ask(HttpMethod.GET, admin, at(program, "/versions"), null)));
    }

    private JsonNode preview(JsonNode program) {
        return ok(ask(HttpMethod.GET, admin, at(program, "/preview"), null));
    }

    private WebTestClient.ResponseSpec noContact(JsonNode program) {
        return ask(HttpMethod.DELETE, admin, at(program, "/contact?revision=" + revision(program)), null);
    }

    /** Changes the step and gives it as the answer shows it, which is what the next read shows. */
    private JsonNode step(long account, JsonNode program, String step, String status, int daysLater) {
        return step(account, program, step, status, false, daysLater);
    }

    private JsonNode step(long account, JsonNode program, String step, String status, boolean leftOut, int daysLater) {
        var answer = ok(change(account, id(program), step, status, leftOut, daysLater));
        assertThat(own(account)).contains(answer);
        return elements(answer.path("ownSteps")).stream()
                .filter(own -> own.path("step").asString().equals(step))
                .findFirst()
                .orElseThrow();
    }

    /** An open step that the person moved some days later, or not. */
    private static JsonNode openStep(String step, String originally, String due, int daysLater) {
        return json("""
                {"step": "%s", "originallyDueOn": "%s", "dueOn": "%s", "daysLater": %d, "status": "OPEN", "leftOut": false}
                """.formatted(step, originally, due, daysLater));
    }

    private static JsonNode unchanged(String step, String date) {
        return openStep(step, date, date, 0);
    }

    private DataOwner plans() {
        return dataOwners.stream()
                .filter(part -> part.owner() == Owner.PLANS)
                .findFirst()
                .orElseThrow();
    }

    private PersonDataContributor store(String name) {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** One step as the file shows it that a person downloads. */
    private static JsonNode exported(
            Workspace in, JsonNode program, String step, int daysLater, boolean leftOut, @Nullable JsonNode doneAt) {
        var row = (ObjectNode) json("{}");
        row.put("workspace", in.getWorkspaceSlug())
                .put("programId", id(program).toString())
                .put("step", step)
                .put("daysLater", daysLater)
                .put("leftOut", leftOut);
        if (doneAt != null) row.set("doneAt", doneAt);
        return row;
    }

    private <T> T asOwner(long account, Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private static String text(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private static Map<String, Object> refusal(WebTestClient.ResponseSpec response) {
        return problem(response, 404);
    }

    private static JsonNode person(long account, String name) {
        return json("{\"accountId\":\"%d\",\"name\":\"%s\"}".formatted(account, name));
    }

    /** The accounts that the programs of the first workspace name in this role. */
    private List<@Nullable Long> rows(String role) {
        return owner.queryForList(
                "SELECT account_id FROM plan_program_person WHERE workspace_id = ? AND role = ? ORDER BY account_id",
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

    /** A member whom the provider knows and who never signed in, as a sync brings them. */
    private long unclaimed(String name, String subject) {
        long account = registry.ensureHuman(identity(subject), name).requireAccountId();
        workspaceMembershipService.createMembership(course, account, WorkspaceRole.MEMBER);
        return account;
    }

    private PersonIdentity identity(String subject) {
        return new PersonIdentity(Objects.requireNonNull(ensureGitHubProvider().getId()), subject, null);
    }
}
