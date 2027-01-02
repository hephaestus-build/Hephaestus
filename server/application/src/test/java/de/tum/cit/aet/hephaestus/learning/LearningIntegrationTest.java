package de.tum.cit.aet.hephaestus.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.learning.activities.dto.LearningActivityDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningAdoptionController;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningAdoptionService;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogTagRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningCatalogEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningCatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDecisionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.OfferedLearningDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.SaveLearningCatalogEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.SetCatalogOfferedRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.ShownPictureDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.TakeOfferedLearningRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPlaceDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningVersionTextDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LinkedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.PublishLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SetLearningStateRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.UseLearningVersionRequestDTO;
import de.tum.cit.aet.hephaestus.learning.outcomes.dto.LearningOutcomeDTO;
import de.tum.cit.aet.hephaestus.learning.outcomes.dto.UpdateCompetencyLookRequestDTO;
import de.tum.cit.aet.hephaestus.learning.resources.dto.LearningResourceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionOperations;

/** Learning as its readers, the workspace admins and the instance admins use it. */
@OwnerScope.StoredOwnerOperation
class LearningIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TESTS = "small-tests";
    private static final String TESTING = "testing";
    private static final String SVG =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><title>A test</title></svg>";

    @Autowired
    WebTestClient client;

    @Autowired
    LearningCatalog catalog;

    @Autowired
    LearningAdoptionService adoption;

    @Autowired
    LearningEntries published;

    @Autowired
    OwnerScope owners;

    @Autowired
    MeetingTransactions meetings;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionOperations transactions;

    @Autowired
    WorkspacePurgeAdmission admission;

    /** The criteria of the shipped Workflows name practices, so they go before the entries. */
    @Autowired
    @Qualifier("workflowWorkspacePurgeContributor")
    WorkspacePurgeContributor workflowPurge;

    @Autowired
    @Qualifier("learningWorkspacePurgeContributor")
    WorkspacePurgeContributor purge;

    @Test
    @WithAdminUser
    void shouldShowPeopleOnlyPublishedWordsAndKeepEveryVersion() {
        var at = learning("learn-life");
        create(at, competency(TESTING));
        create(at, practice(TESTS, "First words", TESTING));

        get(at + "/entries/" + TESTS, HttpStatus.NOT_FOUND);
        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class)).isEmpty();

        publish(at, TESTING);
        publish(at, TESTS);
        var saved = startDraft(at, TESTS, 1, words("Second words"));
        var read = read(at + "/entries/" + TESTS, LearningEntryDTO.class);
        assertThat(read.name()).isEqualTo("First words");
        assertThat(read.helpsWith()).extracting(LinkedLearningEntryDTO::key).containsExactly(TESTING);
        publish(at, TESTS, saved.revision());

        assertThat(read(at + "/entries/" + TESTS, LearningEntryDTO.class).name())
                .isEqualTo("Second words");
        assertThat(list(at + "/entries/" + TESTS + "/versions", LearningVersionDTO[].class))
                .extracting(LearningVersionDTO::number, LearningVersionDTO::name, LearningVersionDTO::current)
                .containsExactly(tuple(2, "Second words", true), tuple(1, "First words", false));
        var first = version(at, TESTS, 1);
        assertThat(first.page()).isEqualTo(words("First words").page());
        assertThat(first.pictures()).extracting(LearningPictureDTO::svg).containsExactly(SVG);
        get(at + "/entries/" + TESTS + "/versions/3", HttpStatus.NOT_FOUND);

        var back = new UseLearningVersionRequestDTO(2);
        send(HttpMethod.POST, at + "/entries/" + TESTS + "/versions/1/use", back, HttpStatus.OK);
        assertThat(read(at + "/entries/" + TESTS, LearningEntryDTO.class).name())
                .isEqualTo("First words");
    }

    @Test
    @WithAdminUser
    void shouldRecordWhatAnAdminChangedWithoutTheTextOfThePage() {
        var at = learning("learn-audit");
        create(at, practice(TESTS, "First words"));
        publish(at, TESTS);
        state(at, TESTS, LearningState.ARCHIVED);

        var rows = PostgreSQLTestContainer.ownerJdbc().queryForList("""
                SELECT action,array_to_string(changed_keys,',') AS changed,
                  concat_ws(' ',old_value::text,new_value::text) AS said
                FROM config_audit_event WHERE entity_type='LEARNING_ENTRY' ORDER BY id
                """);
        assertThat(rows).extracting(row -> row.get("action")).containsExactly("CREATED", "UPDATED", "UPDATED");
        assertThat(rows.getLast()).containsEntry("changed", "state");
        assertThat(rows)
                .extracting(row -> String.valueOf(row.get("said")))
                .allSatisfy(said -> assertThat(said).contains("First words").doesNotContain("Why it helps"));
    }

    @Test
    @WithAdminUser
    void shouldRefuseToSaveOrPublishADraftThatSomebodyElseChanged() {
        var at = learning("learn-stale");
        create(at, practice(TESTS, "First words"));
        int seen = revision(at, TESTS);
        int theirs = saveDraft(at, TESTS, seen, words("Theirs")).revision();
        var draft = at + "/entries/" + TESTS + "/draft";

        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(seen, null, false, words("Mine")))
                .jsonPath("$.reason")
                .isEqualTo("CHANGED")
                .jsonPath("$.updatedBy")
                .isNotEmpty();
        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(null, null, false, words("Mine")));
        conflict(HttpMethod.POST, draft + "/publish", new PublishLearningDraftRequestDTO(seen));
        conflict(HttpMethod.DELETE, draft + "?expectedRevision=" + seen, null);
        assertThat(read(draft, LearningDraftDTO.class).name()).isEqualTo("Theirs");

        // The answer got lost, and the browser sends the same save again.
        assertThat(saveDraft(at, TESTS, seen, words("Theirs")).revision()).isEqualTo(theirs);

        publish(at, TESTS, theirs);
        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(theirs, null, false, words("Mine")))
                .jsonPath("$.reason")
                .isEqualTo("GONE");
    }

    @Test
    @WithAdminUser
    void shouldNotTakeAnOldPageForTheDraftThatReplacedItsOwn() {
        var at = learning("learn-replaced");
        var draft = at + "/entries/" + TESTS + "/draft";
        create(at, practice(TESTS, "First words"));
        int deleted = revision(at, TESTS);
        delete(at, TESTS, deleted);
        create(at, practice(TESTS, "Another entry"));
        conflict(
                HttpMethod.PUT,
                draft,
                new SaveLearningDraftRequestDTO(deleted, null, false, words("From an old page")));

        publish(at, TESTS);
        int discarded = startDraft(at, TESTS, 1, words("Discarded")).revision();
        send(HttpMethod.DELETE, draft + "?expectedRevision=" + discarded, null, HttpStatus.NO_CONTENT);
        startDraft(at, TESTS, 1, words("Theirs"));

        conflict(
                HttpMethod.PUT,
                draft,
                new SaveLearningDraftRequestDTO(discarded, null, false, words("From an old page")));
        conflict(HttpMethod.POST, draft + "/publish", new PublishLearningDraftRequestDTO(discarded));
        conflict(HttpMethod.DELETE, draft + "?expectedRevision=" + discarded, null);
        assertThat(read(draft, LearningDraftDTO.class).name()).isEqualTo("Theirs");
    }

    @Test
    @WithAdminUser
    void shouldChangeAnEntryOnlyAsTheAdminSawIt() {
        var at = learning("learn-seen");
        var entry = at + "/entries/" + TESTS;
        create(at, practice(TESTS, "First words"));
        int draft = revision(at, TESTS);
        publish(at, TESTS);
        conflict(HttpMethod.DELETE, deletion(at, TESTS, draft), null);

        publish(at, TESTS, startDraft(at, TESTS, 1, words("Theirs")).revision());
        conflict(
                HttpMethod.PUT,
                entry + "/draft",
                new SaveLearningDraftRequestDTO(null, 1, false, words("From version 1")));

        var use = entry + "/versions/1/use";
        send(HttpMethod.POST, use, new UseLearningVersionRequestDTO(2), HttpStatus.OK);
        // The answer got lost, and the browser sends the same choice again.
        send(HttpMethod.POST, use, new UseLearningVersionRequestDTO(2), HttpStatus.OK);
        conflict(HttpMethod.POST, entry + "/versions/2/use", new UseLearningVersionRequestDTO(2000));

        int newer = startDraft(at, TESTS, 1, words("Their draft")).revision();
        // People read this entry, so it stays. An admin can archive it.
        conflict(HttpMethod.DELETE, deletion(at, TESTS, newer), null);
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class))
                .singleElement()
                .satisfies(shown -> assertThat(shown.currentVersion()).isEqualTo(1));
        state(at, TESTS, LearningState.ARCHIVED);
    }

    @Test
    @WithAdminUser
    void shouldTakeOnlyTheTextsThatTheAdminRead() {
        var at = learning("learn-read");
        var competency = catalog.offered().values().iterator().next();
        var read = offeredText(at, competency.key());

        var practice = competency.content().helpedBy().stream()
                .filter(key ->
                        Objects.requireNonNull(catalog.offered().get(key)).type() == LearningType.PRACTICE)
                .findFirst()
                .orElseThrow();
        changeCatalog(practice, words("A practice that nobody read"));

        conflict(HttpMethod.POST, at + "/catalog/" + competency.key(), read);
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseToPublishAnUnfinishedPage() {
        var at = learning("learn-rules");
        create(at, practice(TESTS, "Small tests"));
        int unfinished = saveDraft(
                        at,
                        TESTS,
                        revision(at, TESTS),
                        new LearningContentDTO(
                                "Small tests", "", null, List.of(), null, null, LearningSource.PAGE, null, null))
                .revision();

        send(
                HttpMethod.POST,
                at + "/entries/" + TESTS + "/draft/publish",
                new PublishLearningDraftRequestDTO(unfinished),
                HttpStatus.BAD_REQUEST);
        // Without another version, the entry itself goes.
        send(
                HttpMethod.DELETE,
                at + "/entries/" + TESTS + "/draft?expectedRevision=" + unfinished,
                null,
                HttpStatus.BAD_REQUEST);
        delete(at, TESTS, unfinished);
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseACharacterThatCannotBeStored() {
        var at = learning("learn-characters");

        send(HttpMethod.POST, at + "/entries", practice(TESTS, "Small\u0000tests"), HttpStatus.BAD_REQUEST);
    }

    @Test
    @WithAdminUser
    void shouldHideAnArchivedEntryFromTheListsAndBringItBack() {
        var at = learning("learn-archive");
        create(at, competency(TESTING));
        create(at, practice(TESTS, "Small tests", TESTING));
        publish(at, TESTING);
        publish(at, TESTS);

        state(at, TESTING, LearningState.ARCHIVED);
        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class)).isEmpty();
        assertThat(list(at + "/resources", LearningResourceDTO[].class))
                .singleElement()
                .satisfies(practice -> assertThat(practice.helpsWith())
                        .as("without an outcome in use")
                        .isEmpty());
        assertThat(read(at + "/entries/" + TESTING, LearningEntryDTO.class).state())
                .isEqualTo(LearningState.ARCHIVED);

        state(at, TESTING, LearningState.ACTIVE);
        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class))
                .singleElement()
                .satisfies(competency -> assertThat(competency.helpedBy())
                        .extracting(LinkedLearningEntryDTO::key)
                        .containsExactly(TESTS));
    }

    @Test
    @WithAdminUser
    void shouldNamePublishedEntriesToOtherModulesAlsoWhenTheyAreArchived() {
        var workspace = workspace("learn-names", persistUser("admin"));
        var at = path(workspace);
        create(at, competency(TESTING));
        create(at, practice(TESTS, "Small tests", TESTING));
        create(at, practice("never-published", "A draft"));
        publish(at, TESTING);
        publish(at, TESTS);
        state(at, TESTS, LearningState.ARCHIVED);
        long id = Objects.requireNonNull(workspace.getId());

        var entries = bound(id, () -> published.withKeys(id, List.of(TESTS, "never-published", "unknown")));

        assertThat(entries).singleElement().satisfies(entry -> {
            assertThat(entry.name()).isEqualTo("Small tests");
            assertThat(entry.state()).isEqualTo(LearningState.ARCHIVED);
            assertThat(entry.helpsWith()).containsExactly(TESTING);
        });
        assertThat(bound(
                        id,
                        () -> published.withIds(id, List.of(entries.getFirst().id()))))
                .isEqualTo(entries);
        assertThat(bound(id, () -> published.inUse(id))).singleElement().satisfies(entry -> {
            assertThat(entry.key()).isEqualTo(TESTING);
            assertThat(entry.helpedBy()).as("without the archived practice").isEmpty();
        });
    }

    @Test
    @WithAdminUser
    void shouldGiveOtherModulesTheEntriesInTheirOrderAndTheWordsOfAnEarlierVersion() {
        var admin = persistUser("admin");
        var workspace = workspace("learn-reads", admin);
        var at = path(workspace);
        create(at, competency(TESTING));
        create(at, competency("reviewing"));
        create(at, practice("first", "Zebra", TESTING));
        create(at, practice("second", "Apple", TESTING, "reviewing"));
        for (var key : List.of(TESTING, "reviewing", "first", "second")) publish(at, key);
        long id = Objects.requireNonNull(workspace.getId());

        var inUse = bound(id, () -> published.inUse(id));

        assertThat(inUse)
                .extracting(LearningEntries.Entry::key)
                .containsExactly(TESTING, "reviewing", "second", "first");
        assertThat(inUse.getFirst().helpedBy()).as("in the order of the links").containsExactly("first", "second");
        assertThat(inUse.getFirst().icon()).isEqualTo(competency(TESTING).icon());
        assertThat(inUse.get(2).helpsWith()).containsExactly(TESTING, "reviewing");

        long zebra = inUse.getLast().versionId();
        publish(at, "first", startDraft(at, "first", 1, words("New words")).revision());
        long newest = bound(id, () -> published.withKeys(id, List.of("first")))
                .getFirst()
                .versionId();
        startDraft(at, "first", 2, words("Unpublished"));
        state(at, "first", LearningState.ARCHIVED);
        // The next two numbers: the draft, and a version that nobody has.
        var wanted = List.of(zebra, newest, newest + 1, newest + 2);
        var versions = bound(id, () -> published.versions(id, wanted));

        assertThat(versions).containsOnlyKeys(zebra, newest);
        assertThat(versions.get(zebra)).satisfies(version -> {
            assertThat(version.name()).isEqualTo("Zebra");
            assertThat(version.page()).isNotBlank();
            assertThat(version.current()).isFalse();
            assertThat(version.state()).isEqualTo(LearningState.ARCHIVED);
        });
        assertThat(Objects.requireNonNull(versions.get(newest)).current()).isTrue();

        long other =
                Objects.requireNonNull(workspace("learn-reads-other", admin).getId());
        assertThat(bound(other, () -> published.versions(other, wanted))).isEmpty();
    }

    /**
     * Evidence counts for what the named entry helps with directly, and for the competencies of a learning outcome. It
     * never counts for an outcome that only an activity of the named resource helps with.
     */
    @Test
    @WithAdminUser
    void shouldSayForWhichOutcomesEvidenceCountsAndWhatToOfferBesideIt() {
        var admin = persistUser("admin");
        var workspace = workspace("learn-evidence", admin);
        var at = path(workspace);
        create(at, competency(TESTING));
        create(at, competency("reviewing"));
        create(at, entry(LearningType.LEARNING_OUTCOME, "write-a-test", TESTING));
        create(at, entry(LearningType.ACTIVITY, "test-one-bug", "write-a-test"));
        create(at, practice(TESTS, "Small tests", "write-a-test"));
        create(at, practice("red-first", "Red first", "test-one-bug"));
        create(at, entry(LearningType.GUIDE, "how-to-test", TESTS));
        create(at, entry(LearningType.CASE, "a-bug-came-back", TESTING));
        create(at, entry(LearningType.GUIDE, "never-published", TESTING));
        for (var key : List.of(
                TESTING,
                "reviewing",
                "write-a-test",
                "test-one-bug",
                TESTS,
                "red-first",
                "how-to-test",
                "a-bug-came-back")) publish(at, key);
        long id = Objects.requireNonNull(workspace.getId());

        assertThat(outcomes(id, TESTS)).containsExactlyInAnyOrder("write-a-test", TESTING);
        assertThat(outcomes(id, "write-a-test")).containsExactlyInAnyOrder("write-a-test", TESTING);
        assertThat(outcomes(id, "a-bug-came-back")).containsExactly(TESTING);
        assertThat(outcomes(id, "red-first")).as("only through an activity").isEmpty();
        assertThat(outcomes(id, "how-to-test")).as("only through a practice").isEmpty();
        assertThat(offers(id, TESTS))
                .as("what helps with the practice, then with its learning outcome, then with its competency")
                .containsExactly("how-to-test", "test-one-bug", "a-bug-came-back");
        assertThat(offers(id, "red-first")).containsExactly("test-one-bug");

        state(at, "write-a-test", LearningState.ARCHIVED);
        assertThat(outcomes(id, TESTS))
                .as("an archived outcome passes nothing on")
                .isEmpty();
        assertThat(offers(id, TESTS)).containsExactly("how-to-test");

        long other =
                Objects.requireNonNull(workspace("learn-evidence-other", admin).getId());
        var named = ids(id, TESTS);
        assertThat(bound(other, () -> published.outcomes(other, named))).isEmpty();
        assertThat(bound(other, () -> published.offers(other, named))).isEmpty();
    }

    private List<Long> ids(long workspace, String key) {
        return bound(
                workspace,
                () -> published.withKeys(workspace, List.of(key)).stream()
                        .map(LearningEntries.Entry::id)
                        .toList());
    }

    private List<String> outcomes(long workspace, String named) {
        var ids = ids(workspace, named);
        return bound(
                workspace,
                () -> published
                        .withIds(
                                workspace,
                                published.outcomes(workspace, ids).values().stream()
                                        .flatMap(Set::stream)
                                        .toList())
                        .stream()
                        .map(LearningEntries.Entry::key)
                        .toList());
    }

    private List<String> offers(long workspace, String named) {
        var ids = ids(workspace, named);
        return bound(
                workspace,
                () -> published.offers(workspace, ids).stream()
                        .map(LearningEntries.Entry::key)
                        .toList());
    }

    @Test
    @WithAdminUser
    void shouldListEachKindAndRefuseALinkThatGoesUp() {
        var at = learning("learn-kinds-apart");
        create(at, competency(TESTING));
        create(at, entry(LearningType.LEARNING_OUTCOME, "write-a-test", TESTING));
        create(at, entry(LearningType.ACTIVITY, "test-one-bug", TESTING, "write-a-test"));
        create(at, entry(LearningType.GUIDE, "how-to-test", "test-one-bug"));
        create(at, practice(TESTS, "Small tests", "test-one-bug"));
        for (var key : List.of(TESTING, "write-a-test", "test-one-bug", "how-to-test", TESTS)) publish(at, key);

        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class))
                .extracting(LearningOutcomeDTO::key, LearningOutcomeDTO::type)
                .containsExactly(
                        tuple(TESTING, LearningType.COMPETENCY), tuple("write-a-test", LearningType.LEARNING_OUTCOME));
        assertThat(list(at + "/activities", LearningActivityDTO[].class))
                .singleElement()
                .satisfies(activity -> {
                    assertThat(activity.doneWhen()).isEqualTo("The test fails without the change.");
                    assertThat(activity.minutes()).isEqualTo(30);
                    assertThat(activity.helpsWith())
                            .extracting(LinkedLearningEntryDTO::key)
                            .containsExactly(TESTING, "write-a-test");
                    assertThat(activity.helpedBy())
                            .extracting(LinkedLearningEntryDTO::key)
                            .containsExactly("how-to-test", TESTS);
                });
        // A link says what a reader needs to choose, so that a page reads no other list for it.
        assertThat(read(at + "/entries/" + TESTING, LearningEntryDTO.class).helpedBy())
                .filteredOn(link -> link.key().equals("test-one-bug"))
                .singleElement()
                .satisfies(link -> {
                    assertThat(link.summary())
                            .isEqualTo(read(at + "/entries/test-one-bug", LearningEntryDTO.class)
                                    .summary());
                    assertThat(link.minutes()).isEqualTo(30);
                    assertThat(link.source()).isNull();
                });
        assertThat(list(at + "/resources?type=GUIDE", LearningResourceDTO[].class))
                .extracting(LearningResourceDTO::key)
                .containsExactly("how-to-test");

        send(
                HttpMethod.PUT,
                at + "/entries/" + TESTS + "/helped-by",
                new ChangeKeysRequestDTO(List.of(), List.of("test-one-bug")),
                HttpStatus.BAD_REQUEST);
        send(
                HttpMethod.PUT,
                at + "/entries/" + TESTING + "/helps-with",
                new ChangeKeysRequestDTO(List.of(), List.of("write-a-test")),
                HttpStatus.BAD_REQUEST);
    }

    /** A take brings an activity of a practice also if nobody named the activity. */
    @Test
    @WithAdminUser
    void shouldTakeEverythingThatHelpsStepByStep() {
        var at = learning("learn-steps");
        saveInCatalog("how-to-test", LearningType.GUIDE, guide("How to test"));
        saveInCatalog(TESTS, LearningType.PRACTICE, words("Small tests"), "how-to-test");
        saveInCatalog(
                TESTING,
                LearningType.LEARNING_OUTCOME,
                new LearningContentDTO("Write a test", "For one bug.", null, List.of(), null, null, null, null, null),
                TESTS);
        send(
                HttpMethod.PUT,
                catalogPath("how-to-test"),
                new SaveLearningCatalogEntryRequestDTO(
                        LearningType.GUIDE,
                        entry("how-to-test").tag(),
                        new CatalogContentDTO(guide("How to test"), null, null, List.of(TESTS))),
                HttpStatus.BAD_REQUEST);
        var seen = offeredText(at, TESTING);
        changeCatalog("how-to-test", guide("How to test well"));
        conflict(HttpMethod.POST, at + "/catalog/" + TESTING, seen);

        take(at, TESTING);
        AuditedRequestCheck.acceptBulk(LearningAdoptionController.class, "take", 3);

        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class))
                .extracting(
                        ManagedLearningEntryDTO::key,
                        entry -> entry.helpedBy().stream()
                                .map(LearningRefDTO::key)
                                .toList())
                .containsExactlyInAnyOrder(
                        tuple(TESTING, List.of(TESTS)),
                        tuple(TESTS, List.of("how-to-test")),
                        tuple("how-to-test", List.of()));
    }

    private void saveInCatalog(String key, LearningType type, LearningContentDTO words, String... helpedBy) {
        send(
                HttpMethod.PUT,
                catalogPath(key),
                new SaveLearningCatalogEntryRequestDTO(
                        type, null, new CatalogContentDTO(words, null, null, List.of(helpedBy))),
                HttpStatus.OK);
    }

    private static LearningContentDTO guide(String name) {
        return new LearningContentDTO(
                name, "How to do it.", null, List.of(), null, null, LearningSource.WEB, "https://example.org/a", null);
    }

    /** An entry of a type without a page of its own here. */
    private static CreateLearningEntryRequestDTO entry(LearningType type, String key, String... helpsWith) {
        boolean activity = type == LearningType.ACTIVITY;
        var words = type.kind() == LearningKind.RESOURCE
                ? guide(key)
                : new LearningContentDTO(
                        key,
                        "What it is about.",
                        null,
                        List.of(),
                        activity ? "The test fails without the change." : null,
                        activity ? 30 : null,
                        null,
                        null,
                        null);
        return new CreateLearningEntryRequestDTO(key, type, null, null, List.of(helpsWith), words);
    }

    private <T> T bound(long workspace, Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return read.get();
        }));
    }

    @Test
    @WithAdminUser
    void shouldChangeOrderAndLinksOnlyFromWhatTheAdminSaw() {
        var at = learning("learn-links");
        create(at, competency(TESTING));
        create(at, competency("reviewing"));
        create(at, practice("first", "First", TESTING));
        create(at, practice("second", "Second", TESTING));
        for (var key : List.of(TESTING, "reviewing", "first", "second")) publish(at, key);

        var order = at + "/outcomes/order";
        var turned = new ChangeKeysRequestDTO(List.of(TESTING, "reviewing"), List.of("reviewing", TESTING));
        send(HttpMethod.PUT, order, turned, HttpStatus.NO_CONTENT);
        send(HttpMethod.PUT, order, turned, HttpStatus.NO_CONTENT);
        conflict(
                HttpMethod.PUT,
                order,
                new ChangeKeysRequestDTO(List.of(TESTING), List.of("reviewing", TESTING, "testing-more")));

        send(
                HttpMethod.PUT,
                at + "/entries/" + TESTING + "/helped-by",
                new ChangeKeysRequestDTO(List.of("first", "second"), List.of("second", "first")),
                HttpStatus.NO_CONTENT);
        send(
                HttpMethod.PUT,
                at + "/entries/first/helps-with",
                new ChangeKeysRequestDTO(List.of(TESTING), List.of(TESTING, "reviewing")),
                HttpStatus.NO_CONTENT);
        conflict(
                HttpMethod.PUT,
                at + "/entries/first/helps-with",
                new ChangeKeysRequestDTO(List.of(TESTING), List.of()));

        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class))
                .extracting(
                        LearningOutcomeDTO::key,
                        competency -> competency.helpedBy().stream()
                                .map(LinkedLearningEntryDTO::key)
                                .toList())
                .containsExactly(tuple("reviewing", List.of("first")), tuple(TESTING, List.of("second", "first")));
    }

    @Test
    @WithAdminUser
    void shouldKeepTheEntriesOfTwoWorkspacesApart() {
        var admin = persistUser("admin");
        var one = slugPath("learn-one", admin);
        var two = slugPath("learn-two", admin);
        create(one, practice(TESTS, "Of the first"));
        publish(one, TESTS);

        get(two + "/entries/" + TESTS, HttpStatus.NOT_FOUND);
        create(two, practice(TESTS, "Of the second"));
        delete(two, TESTS, revision(two, TESTS));

        assertThat(read(one + "/entries/" + TESTS, LearningEntryDTO.class).name())
                .isEqualTo("Of the first");
    }

    /** No tool lets this admin open the item, so every answer hides where it is, and a save keeps it. */
    @Test
    @WithAdminUser
    void shouldHideThePlaceFromAnAdminWhoCannotOpenItAndKeepItInASave() {
        var workspace = workspace("learn-closed", persistUser("admin"));
        var at = path(workspace);
        var entry = at + "/entries/our-guide";
        saveInCatalog("our-guide", LearningType.GUIDE, guide("Our guide"));
        take(at, "our-guide");
        startDraft(at, "our-guide", 1, guide("Our guide"));
        long item = pointToAnItem(workspace);

        var draft = read(entry + "/draft", LearningDraftDTO.class);
        assertThat(draft.placeHidden()).isTrue();
        var words = new LearningContentDTO(
                "Other words", "How to do it.", null, List.of(), null, null, LearningSource.ITEM, null, null);
        var saved = saveDraft(at, "our-guide", new SaveLearningDraftRequestDTO(draft.revision(), null, true, words));
        assertThat(saved.placeHidden()).isTrue();
        assertThat(places(workspace)).containsExactly(item);
        var elsewhere = words.at(new LearningPlaceDTO(String.valueOf(item), null, null));
        for (boolean placeHidden : List.of(true, false))
            send(
                    HttpMethod.PUT,
                    entry + "/draft",
                    new SaveLearningDraftRequestDTO(saved.revision(), null, placeHidden, elsewhere),
                    HttpStatus.BAD_REQUEST);
        assertThat(body(entry + "/draft")).doesNotContain("secret.md");

        publish(at, "our-guide", saved.revision());
        changeCatalog("our-guide", guide("The next guide"));
        for (var read : List.of(entry, entry + "/versions/2", at + "/releases"))
            assertThat(body(read))
                    .as(read)
                    .contains("\"placeHidden\":true", "Other words")
                    .doesNotContain("secret.md", "\"" + item + "\"");
        assertThat(saveDraft(at, "our-guide", new SaveLearningDraftRequestDTO(null, 2, true, words))
                        .placeHidden())
                .isTrue();
        assertThat(places(workspace)).as("the version and its new draft").containsExactly(item, item);
    }

    /** Puts the draft of the workspace into an item that nobody here can open. */
    private static long pointToAnItem(Workspace workspace) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long item = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO public.item(workspace_id,kind,submission_id) VALUES (?,'figma.board',1) RETURNING id",
                Long.class,
                workspace.getId()));
        assertThat(owner.update("""
                        UPDATE public.learning_entry_version SET source='ITEM',web_address=NULL,item_id=?,part_type='file',
                            part_key='secret.md',revision=nextval('public.learning_draft_revision_seq')
                        WHERE workspace_id=? AND published_at IS NULL
                        """, item, workspace.getId())).isOne();
        return item;
    }

    private static List<Long> places(Workspace workspace) {
        return PostgreSQLTestContainer.ownerJdbc().queryForList("""
                        SELECT item_id FROM public.learning_entry_version
                        WHERE workspace_id=? AND part_key='secret.md' ORDER BY number
                        """, Long.class, workspace.getId()).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private String body(String path) {
        return Objects.requireNonNull(exchange(HttpMethod.GET, path, null)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    @WithMentorUser
    void shouldLetAMemberReadButNotWrite() {
        var member = persistUser("mentor");
        var workspace = createWorkspace(
                "learn-member", "Member", "learn-member-org", AccountType.ORG, persistUser("learn-member-owner"));
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        var at = path(workspace);

        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class)).isEmpty();
        assertThat(list(at + "/resources", LearningResourceDTO[].class)).isEmpty();
        for (var hidden : List.of(
                "/entries",
                "/catalog",
                "/catalog/" + firstPractice(),
                "/releases",
                "/entries/any-entry/draft",
                "/entries/any-entry/versions")) get(at + hidden, HttpStatus.FORBIDDEN);
        var keys = new ChangeKeysRequestDTO(List.of(), List.of());
        send(HttpMethod.PUT, at + "/outcomes/order", keys, HttpStatus.FORBIDDEN);
        send(HttpMethod.PUT, at + "/entries/any-entry/helped-by", keys, HttpStatus.FORBIDDEN);
        send(
                HttpMethod.PATCH,
                at + "/outcomes/any-entry",
                new UpdateCompetencyLookRequestDTO(null, null),
                HttpStatus.FORBIDDEN);
        send(HttpMethod.POST, at + "/entries", practice(TESTS, "Mine"), HttpStatus.FORBIDDEN);
        send(
                HttpMethod.POST,
                at + "/catalog/" + firstPractice(),
                new TakeOfferedLearningRequestDTO("any"),
                HttpStatus.FORBIDDEN);
        get("/admin/learning-catalog/entries", HttpStatus.FORBIDDEN);
    }

    @Test
    @WithAdminUser
    void shouldGiveANewWorkspaceTheWholeCatalogOnce() {
        var workspace = workspace("learn-install", persistUser("admin"));
        install(workspace);
        var at = path(workspace);

        var offered = catalog.offered();
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class))
                .extracting(ManagedLearningEntryDTO::key)
                .containsExactlyInAnyOrderElementsOf(offered.keySet());
        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class))
                .extracting(
                        LearningOutcomeDTO::key,
                        competency -> competency.helpedBy().stream()
                                .map(LinkedLearningEntryDTO::key)
                                .toList())
                .containsExactlyInAnyOrderElementsOf(offered.values().stream()
                        .filter(entry -> entry.type().kind() == LearningKind.OUTCOME)
                        .map(entry -> tuple(entry.key(), entry.content().helpedBy()))
                        .toList());

        assertThat(list(at + "/outcomes", LearningOutcomeDTO[].class))
                .filteredOn(outcome -> outcome.type() == LearningType.COMPETENCY)
                .extracting(LearningOutcomeDTO::key)
                .as("the competencies in the order of the catalog")
                .containsExactlyElementsOf(competencies());

        var drawn = offered.values().stream()
                .filter(entry -> !entry.content().text().pictures().isEmpty())
                .findFirst()
                .orElseThrow();
        assertThat(read(at + "/entries/" + drawn.key(), LearningEntryDTO.class)).satisfies(entry -> {
            assertThat(entry.page()).isEqualTo(drawn.content().text().page());
            assertThat(entry.pictures())
                    .containsExactlyInAnyOrderElementsOf(drawn.content().text().pictures());
        });

        // What an admin changed after the installation stays.
        var hidden = firstPractice();
        state(at, hidden, LearningState.ARCHIVED);
        install(workspace);
        assertThat(read(at + "/entries/" + hidden, LearningEntryDTO.class).state())
                .isEqualTo(LearningState.ARCHIVED);
    }

    @Test
    void shouldDeleteEveryEntryOfAPurgedWorkspaceAndNoneOfAnother() {
        var owner = persistUser("learn-purge-owner");
        var purged = workspace("learn-purged", owner);
        var kept = workspace("learn-kept", owner);
        install(purged);
        install(kept);

        transactions.executeWithoutResult(status -> {
            long id = Objects.requireNonNull(purged.getId());
            admission.admitWorkspacePurge(id);
            workflowPurge.deleteWorkspaceData(id);
            purge.deleteWorkspaceData(id);
        });

        for (var table : List.of(
                "learning_entry",
                "learning_entry_version",
                "learning_entry_picture",
                "learning_link",
                "learning_settings"))
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList("SELECT DISTINCT workspace_id FROM " + table, Long.class))
                    .as(table)
                    .containsExactly(kept.getId());
    }

    @Test
    @WithAdminUser
    void shouldTakeACompetencyWithEverythingThatHelpsAndLeaveAnOwnEntryAlone() {
        var at = learning("learn-take");
        var competency = catalog.offered().values().iterator().next();
        var helpers = competency.content().helpedBy();
        var own = helpers.getFirst();
        create(at, practice(own, "Something else"));

        take(at, competency.key());
        take(at, competency.key());
        // One row for each entry that came, so not for the own one. The second request adds nothing.
        AuditedRequestCheck.acceptBulk(
                LearningAdoptionController.class,
                "take",
                list(at + "/entries", ManagedLearningEntryDTO[].class).size() - 1);
        AuditedRequestCheck.acceptUnchanged(LearningAdoptionController.class, "take");
        conflict(HttpMethod.POST, at + "/catalog/" + own, offeredText(at, own));
        send(
                HttpMethod.POST,
                at + "/catalog/no-such-entry",
                new TakeOfferedLearningRequestDTO("any"),
                HttpStatus.NOT_FOUND);

        assertThat(read(at + "/entries/" + competency.key(), LearningEntryDTO.class)
                        .helpedBy())
                .extracting(LinkedLearningEntryDTO::key)
                .containsExactlyElementsOf(helpers.subList(1, helpers.size()));
        assertThat(list(at + "/catalog", CatalogItemDTO[].class))
                .filteredOn(item -> item.key().equals(competency.key()))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.taken()).isTrue();
                    assertThat(item.helpedBy().getFirst().keyInUse()).isTrue();
                });
    }

    @Test
    @WithAdminUser
    void shouldShowAnAdminTheWholeTextBeforePeopleReadIt() {
        var at = learning("learn-look");
        var entry = catalog.offered().values().stream()
                .filter(offered -> !offered.content().text().pictures().isEmpty())
                .findFirst()
                .orElseThrow();
        var words = entry.content().text();

        var shown = read(at + "/catalog/" + entry.key(), OfferedLearningDTO.class);
        assertThat(shown.taken()).isFalse();
        assertThat(shown.text().page()).isEqualTo(words.page());
        assertThat(shown.text().pictures())
                .extracting(ShownPictureDTO::svg)
                .containsExactlyElementsOf(
                        words.pictures().stream().map(LearningPictureDTO::svg).toList());
        get(at + "/entries/" + entry.key(), HttpStatus.NOT_FOUND);

        // A newer text with one other drawing: only the digest of that one is another.
        take(at, entry.key());
        AuditedRequestCheck.acceptBulk(
                LearningAdoptionController.class,
                "take",
                list(at + "/entries", ManagedLearningEntryDTO[].class).size());
        var other = new LearningPictureDTO("another.svg", SVG);
        changeCatalog(
                entry.key(),
                new LearningContentDTO(
                        words.name(),
                        words.summary(),
                        words.page() + "\n\n![Another](another.svg)",
                        Stream.concat(words.pictures().stream(), Stream.of(other))
                                .toList(),
                        null,
                        null,
                        LearningSource.PAGE,
                        null,
                        null));
        var release = releases(at).getFirst();
        assertThat(release.offered().pictures())
                .filteredOn(picture -> !release.current().pictures().contains(picture))
                .extracting(ShownPictureDTO::fileName)
                .containsExactly("another.svg");
    }

    @Test
    void shouldCopyAnEntryOnceWhenTwoAdminsTakeItTogether() {
        var workspace = workspace("learn-race", persistUser("learn-race-owner"));
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var key = firstPractice();

        var met = meetings.meet(
                Tx.stopping(() -> take(ctx, key), "INSERT INTO public.learning_entry("),
                Tx.running(() -> take(ctx, key)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(adoption.offered(ctx))
                .filteredOn(CatalogItemDTO::taken)
                .extracting(CatalogItemDTO::key)
                .containsExactly(key);
    }

    private boolean take(WorkspaceContext ctx, String key) {
        adoption.take(ctx, key, adoption.offered(ctx, key).offeredTag());
        return true;
    }

    @Test
    @WithAdminUser
    void shouldOfferANewerTextUntilAnAdminTakesOrDeclinesIt() {
        var at = learning("learn-release");
        var key = firstPractice();
        take(at, key);
        assertThat(releases(at)).isEmpty();
        startDraft(at, key, 1, words("Our next words"));

        changeCatalog(key, words("Newer words"));
        var first = releases(at).getFirst();
        assertThat(first.offered().name()).isEqualTo("Newer words");
        assertThat(first.changedHere()).isFalse();
        assertThat(first.hasDraft()).isTrue();

        // The catalog changes while the admin compares.
        changeCatalog(key, words("Newest words"));
        conflict(HttpMethod.POST, at + "/releases/" + key + "/take", decision(first));
        var second = releases(at).getFirst();
        send(HttpMethod.POST, at + "/releases/" + key + "/keep-own", decision(second), HttpStatus.NO_CONTENT);
        send(HttpMethod.POST, at + "/releases/" + key + "/keep-own", decision(second), HttpStatus.NO_CONTENT);
        assertThat(releases(at)).as("declined").isEmpty();
        assertThat(read(at + "/entries/" + key, LearningEntryDTO.class).name())
                .isEqualTo(first.current().name());

        changeCatalog(key, words("Later words"));
        var third = releases(at).getFirst();
        assertThat(third.changedHere()).isTrue();
        send(HttpMethod.POST, at + "/releases/" + key + "/take", decision(third), HttpStatus.NO_CONTENT);
        assertThat(read(at + "/entries/" + key, LearningEntryDTO.class).name()).isEqualTo("Later words");
        assertThat(releases(at)).isEmpty();

        // The catalog has another text and then stops offering it. An old page cannot take a text that nobody put in
        // use.
        changeCatalog(key, words("Withdrawn words"));
        var withdrawn = releases(at).getFirst();
        offer(key, false);
        conflict(HttpMethod.POST, at + "/releases/" + key + "/take", decision(withdrawn));

        // The draft of the admin is still there, and it can follow the text of the catalog.
        assertThat(read(at + "/entries/" + key + "/draft", LearningDraftDTO.class)
                        .name())
                .isEqualTo("Our next words");
        publish(at, key);
        assertThat(list(at + "/entries/" + key + "/versions", LearningVersionDTO[].class)
                        .getFirst())
                .satisfies(version -> {
                    assertThat(version.name()).isEqualTo("Our next words");
                    assertThat(version.current()).isTrue();
                });
    }

    /** The catalog gives the key of a practice that it dropped to a competency. */
    @Test
    @WithAdminUser
    void shouldNotTakeTheWordsOfAnEntryOfAnotherType() {
        var at = learning("learn-kinds");
        addToCatalog(LearningType.PRACTICE, words("A practice"));
        take(at, TESTS);
        send(HttpMethod.DELETE, catalogPath(TESTS) + "?tag=" + entry(TESTS).tag(), null, HttpStatus.NO_CONTENT);
        addToCatalog(
                LearningType.COMPETENCY,
                new LearningContentDTO("A competency", "To learn.", null, List.of(), null, null, null, null, null));

        assertThat(releases(at)).isEmpty();
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class))
                .singleElement()
                .satisfies(entry -> assertThat(entry.releaseOffered()).isFalse());
        conflict(HttpMethod.POST, at + "/catalog/" + TESTS, offeredText(at, TESTS));
    }

    /** An admin hid a guide, and a later release brings a practice with its key. */
    @Test
    @WithAdminUser
    void shouldKeepTheTypeThatTheAdminSawWhenAReleaseChangesTheTypeOfAnEntry() {
        persistUser("admin");
        var practices = catalog.offered().values().stream()
                .filter(entry -> entry.type() == LearningType.PRACTICE)
                .map(LearningCatalog.Entry::key)
                .limit(2)
                .toList();
        for (var key : practices)
            PostgreSQLTestContainer.ownerJdbc()
                    .update("INSERT INTO learning_catalog_entry(key,type,position) VALUES (?,'COMPETENCY',3)", key);

        changeCatalog(practices.getFirst(), words("Our words"));
        offer(practices.getLast(), false);

        assertThat(entry(practices.getFirst())).satisfies(entry -> {
            assertThat(entry.type()).isEqualTo(LearningType.PRACTICE);
            assertThat(entry.state()).isEqualTo(LearningCatalog.State.CHANGED_HERE);
        });
        assertThat(entry(practices.getLast()).offered()).isFalse();
    }

    /** An upgrade can drop an entry of the release that an admin had hidden, and its row stays. */
    @Test
    @WithAdminUser
    void shouldNotGiveANewEntryTheTypeAndTheExclusionOfADroppedOne() {
        persistUser("admin");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO learning_catalog_entry(key,type,position,excluded_at) VALUES (?,'COMPETENCY',3,now())",
                        TESTS);

        addToCatalog(LearningType.PRACTICE, words("Small tests"));

        assertThat(catalog.offered().get(TESTS))
                .satisfies(entry -> assertThat(entry.type()).isEqualTo(LearningType.PRACTICE));
    }

    private void addToCatalog(LearningType type, LearningContentDTO words) {
        send(
                HttpMethod.PUT,
                catalogPath(TESTS),
                new SaveLearningCatalogEntryRequestDTO(type, null, content(words)),
                HttpStatus.OK);
    }

    @Test
    @WithAdminUser
    void shouldLetAnInstanceAdminChangeTheCatalogAndGoBack() {
        persistUser("admin");
        var key = firstPractice();
        var released = entry(key);
        assertThat(released.state()).isEqualTo(LearningCatalog.State.RELEASED);

        changeCatalog(key, words("Our words"));
        assertThat(entry(key).state()).isEqualTo(LearningCatalog.State.CHANGED_HERE);
        conflict(
                HttpMethod.PUT,
                catalogPath(key),
                new SaveLearningCatalogEntryRequestDTO(
                        released.type(), released.tag(), content(words("From an old page"))));

        offer(key, false);
        assertThat(catalog.offered()).doesNotContainKey(key);
        send(
                HttpMethod.PUT,
                catalogPath(key) + "/own-text",
                new CatalogTagRequestDTO(entry(key).tag()),
                HttpStatus.BAD_REQUEST);

        send(HttpMethod.DELETE, catalogPath(key) + "?tag=" + entry(key).tag(), null, HttpStatus.NO_CONTENT);
        assertThat(entry(key).content()).isEqualTo(released.content());
        assertThat(entry(key).offered()).as("the reset is about the words").isFalse();
    }

    @Test
    @WithAdminUser
    void shouldAddAndOrderTheEntriesOfAnInstance() {
        persistUser("admin");
        addToCatalog(LearningType.PRACTICE, words("Small tests"));
        var competency = new CatalogContentDTO(
                new LearningContentDTO("Testing", "Show that it works.", null, List.of(), null, null, null, null, null),
                "TestTube",
                "amber",
                List.of(TESTS));
        send(
                HttpMethod.PUT,
                catalogPath(TESTING),
                new SaveLearningCatalogEntryRequestDTO(LearningType.COMPETENCY, null, competency),
                HttpStatus.OK);

        var order = competencies();
        assertThat(order).last().isEqualTo(TESTING);
        var turned = order.reversed();
        send(
                HttpMethod.PUT,
                "/admin/learning-catalog/order",
                new ChangeKeysRequestDTO(order, turned),
                HttpStatus.NO_CONTENT);
        assertThat(competencies()).isEqualTo(turned);

        send(HttpMethod.DELETE, catalogPath(TESTS) + "?tag=" + entry(TESTS).tag(), null, HttpStatus.BAD_REQUEST);
        send(HttpMethod.DELETE, catalogPath(TESTING) + "?tag=" + entry(TESTING).tag(), null, HttpStatus.NO_CONTENT);
        send(HttpMethod.DELETE, catalogPath(TESTS) + "?tag=" + entry(TESTS).tag(), null, HttpStatus.NO_CONTENT);
        get(catalogPath(TESTS), HttpStatus.NOT_FOUND);
    }

    private String learning(String slug) {
        return slugPath(slug, persistUser("admin"));
    }

    private String slugPath(String slug, ProviderUser owner) {
        return path(workspace(slug, owner));
    }

    private Workspace workspace(String slug, ProviderUser owner) {
        return createWorkspace(slug, slug, slug + "-org", AccountType.ORG, owner);
    }

    private static String path(Workspace workspace) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/learning";
    }

    private void install(Workspace workspace) {
        transactions.executeWithoutResult(
                status -> events.publishEvent(new WorkspaceCreatedEvent(Objects.requireNonNull(workspace.getId()))));
    }

    private static LearningContentDTO words(String name) {
        return new LearningContentDTO(
                name,
                "What it is about.",
                "## Why it helps\n\n![A test](a-test.svg)",
                List.of(new LearningPictureDTO("a-test.svg", SVG)),
                null,
                null,
                LearningSource.PAGE,
                null,
                null);
    }

    private static CreateLearningEntryRequestDTO competency(String key) {
        return new CreateLearningEntryRequestDTO(
                key,
                LearningType.COMPETENCY,
                "TestTube",
                "amber",
                List.of(),
                new LearningContentDTO(key, "What people learn.", null, List.of(), null, null, null, null, null));
    }

    private static CreateLearningEntryRequestDTO practice(String key, String name, String... competencies) {
        return new CreateLearningEntryRequestDTO(
                key, LearningType.PRACTICE, null, null, List.of(competencies), words(name));
    }

    private void create(String at, CreateLearningEntryRequestDTO request) {
        send(HttpMethod.POST, at + "/entries", request, HttpStatus.CREATED);
    }

    private LearningDraftDTO saveDraft(String at, String key, int revision, LearningContentDTO content) {
        return saveDraft(at, key, new SaveLearningDraftRequestDTO(revision, null, false, content));
    }

    private LearningDraftDTO startDraft(String at, String key, int currentVersion, LearningContentDTO content) {
        return saveDraft(at, key, new SaveLearningDraftRequestDTO(null, currentVersion, false, content));
    }

    private LearningDraftDTO saveDraft(String at, String key, SaveLearningDraftRequestDTO request) {
        return Objects.requireNonNull(exchange(HttpMethod.PUT, at + "/entries/" + key + "/draft", request)
                .expectStatus()
                .isOk()
                .expectBody(LearningDraftDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private LearningVersionTextDTO version(String at, String key, int number) {
        return read(at + "/entries/" + key + "/versions/" + number, LearningVersionTextDTO.class);
    }

    private int revision(String at, String key) {
        return read(at + "/entries/" + key + "/draft", LearningDraftDTO.class).revision();
    }

    private void publish(String at, String key) {
        publish(at, key, revision(at, key));
    }

    private void publish(String at, String key, int revision) {
        send(
                HttpMethod.POST,
                at + "/entries/" + key + "/draft/publish",
                new PublishLearningDraftRequestDTO(revision),
                HttpStatus.OK);
    }

    private void delete(String at, String key, int draftRevision) {
        send(HttpMethod.DELETE, deletion(at, key, draftRevision), null, HttpStatus.NO_CONTENT);
    }

    private static String deletion(String at, String key, int draftRevision) {
        return at + "/entries/" + key + "?expectedRevision=" + draftRevision;
    }

    private void take(String at, String key) {
        send(HttpMethod.POST, at + "/catalog/" + key, offeredText(at, key), HttpStatus.NO_CONTENT);
    }

    private TakeOfferedLearningRequestDTO offeredText(String at, String key) {
        return new TakeOfferedLearningRequestDTO(
                read(at + "/catalog/" + key, OfferedLearningDTO.class).offeredTag());
    }

    private void state(String at, String key, LearningState state) {
        send(
                HttpMethod.PATCH,
                at + "/entries/" + key + "/state",
                new SetLearningStateRequestDTO(state),
                HttpStatus.NO_CONTENT);
    }

    private List<LearningReleaseDTO> releases(String at) {
        return list(at + "/releases", LearningReleaseDTO[].class);
    }

    private static LearningReleaseDecisionDTO decision(LearningReleaseDTO release) {
        return new LearningReleaseDecisionDTO(release.currentVersion(), release.offeredTag());
    }

    /** A practice that nothing helps with, so that taking it adds one entry. */
    private String firstPractice() {
        return catalog.offered().values().stream()
                .filter(entry -> entry.type() == LearningType.PRACTICE
                        && entry.content().helpedBy().isEmpty())
                .findFirst()
                .orElseThrow()
                .key();
    }

    private static String catalogPath(String key) {
        return "/admin/learning-catalog/entries/" + key;
    }

    private LearningCatalogEntryDTO entry(String key) {
        return read(catalogPath(key), LearningCatalogEntryDTO.class);
    }

    private List<String> competencies() {
        return list("/admin/learning-catalog/entries", LearningCatalogItemDTO[].class).stream()
                .filter(entry -> entry.type() == LearningType.COMPETENCY)
                .map(LearningCatalogItemDTO::key)
                .toList();
    }

    private static CatalogContentDTO content(LearningContentDTO words) {
        return new CatalogContentDTO(words, null, null, List.of());
    }

    private void offer(String key, boolean offered) {
        send(
                HttpMethod.PATCH,
                catalogPath(key) + "/offered",
                new SetCatalogOfferedRequestDTO(entry(key).tag(), offered),
                HttpStatus.OK);
    }

    private void changeCatalog(String key, LearningContentDTO words) {
        var now = entry(key);
        send(
                HttpMethod.PUT,
                catalogPath(key),
                new SaveLearningCatalogEntryRequestDTO(now.type(), now.tag(), content(words)),
                HttpStatus.OK);
    }

    private WebTestClient.ResponseSpec exchange(HttpMethod method, String path, @Nullable Object body) {
        var request = client.method(method).uri(path).headers(TestAuthUtils.withCurrentUser());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        return request.exchange();
    }

    private void send(HttpMethod method, String path, @Nullable Object body, HttpStatus expected) {
        exchange(method, path, body)
                .expectStatus()
                .isEqualTo(expected)
                .expectBody()
                .returnResult();
    }

    private WebTestClient.BodyContentSpec conflict(HttpMethod method, String path, @Nullable Object body) {
        return exchange(method, path, body)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody();
    }

    private void get(String path, HttpStatus expected) {
        send(HttpMethod.GET, path, null, expected);
    }

    private <T> T read(String path, Class<T> type) {
        return Objects.requireNonNull(exchange(HttpMethod.GET, path, null)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private <T> List<T> list(String path, Class<T[]> type) {
        return List.of(read(path, type));
    }
}
