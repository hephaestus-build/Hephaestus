package de.tum.cit.aet.hephaestus.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.learning.catalog.LearningCatalog;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.LearningAdoptionController;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.LearningAdoptionService;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.CatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.LearningReleaseDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.LearningReleaseDecisionDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.OfferedLearningDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.ShownPictureDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.TakeOfferedLearningRequestDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogTagRequestDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.LearningCatalogEntryDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.LearningCatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.SaveLearningCatalogEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.SetCatalogOfferedRequestDTO;
import de.tum.cit.aet.hephaestus.learning.competencies.dto.UpdateCompetencyLookRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.material.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.CompetencyDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningMaterialDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionTextDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.PublishLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.SetLearningStateRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.UseLearningVersionRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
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

    @Test
    @WithAdminUser
    void shouldShowPeopleOnlyPublishedWordsAndKeepEveryVersion() {
        var at = learning("learn-life");
        create(at, competency(TESTING));
        create(at, material(TESTS, "First words", TESTING));

        get(at + "/entries/" + TESTS, HttpStatus.NOT_FOUND);
        assertThat(list(at + "/competencies", CompetencyDTO[].class)).isEmpty();

        publish(at, TESTING);
        publish(at, TESTS);
        var saved = startDraft(at, TESTS, 1, words("Second words"));
        var read = read(at + "/entries/" + TESTS, LearningEntryDTO.class);
        assertThat(read.name()).isEqualTo("First words");
        assertThat(read.competencies()).extracting(LearningRefDTO::key).containsExactly(TESTING);
        publish(at, TESTS, saved.revision());

        assertThat(read(at + "/entries/" + TESTS, LearningEntryDTO.class).name())
                .isEqualTo("Second words");
        assertThat(list(at + "/entries/" + TESTS + "/versions", LearningVersionDTO[].class))
                .extracting(LearningVersionDTO::number, LearningVersionDTO::name, LearningVersionDTO::current)
                .containsExactly(tuple(2, "Second words", true), tuple(1, "First words", false));
        var first = read(at + "/entries/" + TESTS + "/versions/1", LearningVersionTextDTO.class);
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
    void shouldRefuseToSaveOrPublishADraftThatSomebodyElseChanged() {
        var at = learning("learn-stale");
        create(at, material(TESTS, "First words"));
        int seen = revision(at, TESTS);
        int theirs = saveDraft(at, TESTS, seen, words("Theirs")).revision();
        var draft = at + "/entries/" + TESTS + "/draft";

        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(seen, null, words("Mine")))
                .jsonPath("$.reason")
                .isEqualTo("CHANGED")
                .jsonPath("$.updatedBy")
                .isNotEmpty();
        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(null, null, words("Mine")));
        conflict(HttpMethod.POST, draft + "/publish", new PublishLearningDraftRequestDTO(seen));
        conflict(HttpMethod.DELETE, draft + "?revision=" + seen, null);
        assertThat(read(draft, LearningDraftDTO.class).name()).isEqualTo("Theirs");

        // The answer got lost, and the browser sends the same save again.
        assertThat(saveDraft(at, TESTS, seen, words("Theirs")).revision()).isEqualTo(theirs);

        publish(at, TESTS, theirs);
        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(theirs, null, words("Mine")))
                .jsonPath("$.reason")
                .isEqualTo("GONE");
    }

    @Test
    @WithAdminUser
    void shouldNotTakeAnOldPageForTheDraftThatReplacedItsOwn() {
        var at = learning("learn-replaced");
        var draft = at + "/entries/" + TESTS + "/draft";
        create(at, material(TESTS, "First words"));
        int deleted = revision(at, TESTS);
        delete(at, TESTS, null, deleted);
        create(at, material(TESTS, "Another entry"));
        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(deleted, null, words("From an old page")));

        publish(at, TESTS);
        int discarded = startDraft(at, TESTS, 1, words("Discarded")).revision();
        send(HttpMethod.DELETE, draft + "?revision=" + discarded, null, HttpStatus.NO_CONTENT);
        startDraft(at, TESTS, 1, words("Theirs"));

        conflict(HttpMethod.PUT, draft, new SaveLearningDraftRequestDTO(discarded, null, words("From an old page")));
        conflict(HttpMethod.POST, draft + "/publish", new PublishLearningDraftRequestDTO(discarded));
        conflict(HttpMethod.DELETE, draft + "?revision=" + discarded, null);
        assertThat(read(draft, LearningDraftDTO.class).name()).isEqualTo("Theirs");
    }

    @Test
    @WithAdminUser
    void shouldChangeAnEntryOnlyAsTheAdminSawIt() {
        var at = learning("learn-seen");
        var entry = at + "/entries/" + TESTS;
        create(at, material(TESTS, "First words"));
        int draft = revision(at, TESTS);
        publish(at, TESTS);
        conflict(HttpMethod.DELETE, deletion(at, TESTS, null, draft), null);

        publish(at, TESTS, startDraft(at, TESTS, 1, words("Theirs")).revision());
        conflict(HttpMethod.PUT, entry + "/draft", new SaveLearningDraftRequestDTO(null, 1, words("From version 1")));
        conflict(HttpMethod.DELETE, deletion(at, TESTS, 1, null), null);

        var use = entry + "/versions/1/use";
        send(HttpMethod.POST, use, new UseLearningVersionRequestDTO(2), HttpStatus.OK);
        // The answer got lost, and the browser sends the same choice again.
        send(HttpMethod.POST, use, new UseLearningVersionRequestDTO(2), HttpStatus.OK);
        conflict(HttpMethod.POST, entry + "/versions/2/use", new UseLearningVersionRequestDTO(2000));

        int newer = startDraft(at, TESTS, 1, words("Their draft")).revision();
        conflict(HttpMethod.DELETE, deletion(at, TESTS, 1, null), null);
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class))
                .singleElement()
                .satisfies(shown -> assertThat(shown.currentVersion()).isEqualTo(1));
        delete(at, TESTS, 1, newer);
    }

    @Test
    @WithAdminUser
    void shouldTakeOnlyTheTextsThatTheAdminRead() {
        var at = learning("learn-read");
        var competency = catalog.offered().values().iterator().next();
        var read = offeredText(at, competency.key());

        changeCatalog(competency.content().material().getFirst(), words("A material that nobody read"));

        conflict(HttpMethod.POST, at + "/catalog/" + competency.key(), read);
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseToPublishAnUnfinishedPage() {
        var at = learning("learn-rules");
        create(at, material(TESTS, "Small tests"));
        int unfinished = saveDraft(
                        at, TESTS, revision(at, TESTS), new LearningContentDTO("Small tests", "", null, List.of()))
                .revision();

        send(
                HttpMethod.POST,
                at + "/entries/" + TESTS + "/draft/publish",
                new PublishLearningDraftRequestDTO(unfinished),
                HttpStatus.BAD_REQUEST);
        // Without another version, the entry itself goes.
        send(
                HttpMethod.DELETE,
                at + "/entries/" + TESTS + "/draft?revision=" + unfinished,
                null,
                HttpStatus.BAD_REQUEST);
        delete(at, TESTS, null, unfinished);
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseACharacterThatCannotBeStored() {
        var at = learning("learn-characters");

        send(HttpMethod.POST, at + "/entries", material(TESTS, "Small\u0000tests"), HttpStatus.BAD_REQUEST);
    }

    @Test
    @WithAdminUser
    void shouldHideAnArchivedEntryFromTheListsAndBringItBack() {
        var at = learning("learn-archive");
        create(at, competency(TESTING));
        create(at, material(TESTS, "Small tests", TESTING));
        publish(at, TESTING);
        publish(at, TESTS);

        state(at, TESTING, LearningState.ARCHIVED);
        assertThat(list(at + "/competencies", CompetencyDTO[].class)).isEmpty();
        assertThat(list(at + "/material", LearningMaterialDTO[].class))
                .singleElement()
                .satisfies(material -> assertThat(material.competencies())
                        .as("people find it under Other")
                        .isEmpty());
        assertThat(read(at + "/entries/" + TESTING, LearningEntryDTO.class).state())
                .isEqualTo(LearningState.ARCHIVED);

        state(at, TESTING, LearningState.ACTIVE);
        assertThat(list(at + "/competencies", CompetencyDTO[].class))
                .singleElement()
                .satisfies(competency -> assertThat(competency.material())
                        .extracting(LearningRefDTO::key)
                        .containsExactly(TESTS));
    }

    @Test
    @WithAdminUser
    void shouldNamePublishedEntriesToOtherModulesAlsoWhenTheyAreArchived() {
        var workspace = workspace("learn-names", persistUser("admin"));
        var at = path(workspace);
        create(at, competency(TESTING));
        create(at, material(TESTS, "Small tests", TESTING));
        create(at, material("never-published", "A draft"));
        publish(at, TESTING);
        publish(at, TESTS);
        state(at, TESTS, LearningState.ARCHIVED);
        long id = Objects.requireNonNull(workspace.getId());

        var entries = bound(id, () -> published.withKeys(id, List.of(TESTS, "never-published", "unknown")));

        assertThat(entries).singleElement().satisfies(entry -> {
            assertThat(entry.name()).isEqualTo("Small tests");
            assertThat(entry.state()).isEqualTo(LearningState.ARCHIVED);
            assertThat(entry.competencies()).containsExactly(TESTING);
        });
        assertThat(bound(
                        id,
                        () -> published.withIds(id, List.of(entries.getFirst().id()))))
                .isEqualTo(entries);
        assertThat(bound(id, () -> published.inUse(id))).singleElement().satisfies(entry -> {
            assertThat(entry.key()).isEqualTo(TESTING);
            assertThat(entry.material()).as("without the archived material").isEmpty();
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
        create(at, material("first", "Zebra", TESTING));
        create(at, material("second", "Apple", TESTING, "reviewing"));
        for (var key : List.of(TESTING, "reviewing", "first", "second")) publish(at, key);
        long id = Objects.requireNonNull(workspace.getId());

        var inUse = bound(id, () -> published.inUse(id));

        assertThat(inUse)
                .extracting(LearningEntries.Entry::key)
                .containsExactly(TESTING, "reviewing", "second", "first");
        assertThat(inUse.getFirst().material()).as("in the order of the links").containsExactly("first", "second");
        assertThat(inUse.getFirst().icon()).isEqualTo(competency(TESTING).icon());
        assertThat(inUse.get(2).competencies()).containsExactly(TESTING, "reviewing");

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
        create(at, material("first", "First", TESTING));
        create(at, material("second", "Second", TESTING));
        for (var key : List.of(TESTING, "reviewing", "first", "second")) publish(at, key);

        var order = at + "/competencies/order";
        var turned = new ChangeKeysRequestDTO(List.of(TESTING, "reviewing"), List.of("reviewing", TESTING));
        send(HttpMethod.PUT, order, turned, HttpStatus.NO_CONTENT);
        send(HttpMethod.PUT, order, turned, HttpStatus.NO_CONTENT);
        conflict(
                HttpMethod.PUT,
                order,
                new ChangeKeysRequestDTO(List.of(TESTING), List.of("reviewing", TESTING, "testing-more")));

        send(
                HttpMethod.PUT,
                at + "/entries/" + TESTING + "/material",
                new ChangeKeysRequestDTO(List.of("first", "second"), List.of("second", "first")),
                HttpStatus.NO_CONTENT);
        send(
                HttpMethod.PUT,
                at + "/entries/first/competencies",
                new ChangeKeysRequestDTO(List.of(TESTING), List.of(TESTING, "reviewing")),
                HttpStatus.NO_CONTENT);
        conflict(
                HttpMethod.PUT,
                at + "/entries/first/competencies",
                new ChangeKeysRequestDTO(List.of(TESTING), List.of()));

        assertThat(list(at + "/competencies", CompetencyDTO[].class))
                .extracting(
                        CompetencyDTO::key,
                        competency -> competency.material().stream()
                                .map(LearningRefDTO::key)
                                .toList())
                .containsExactly(tuple("reviewing", List.of("first")), tuple(TESTING, List.of("second", "first")));
    }

    @Test
    @WithAdminUser
    void shouldKeepTheEntriesOfTwoWorkspacesApart() {
        var admin = persistUser("admin");
        var one = slugPath("learn-one", admin);
        var two = slugPath("learn-two", admin);
        create(one, material(TESTS, "Of the first"));
        publish(one, TESTS);

        get(two + "/entries/" + TESTS, HttpStatus.NOT_FOUND);
        create(two, material(TESTS, "Of the second"));
        delete(two, TESTS, null, revision(two, TESTS));

        assertThat(read(one + "/entries/" + TESTS, LearningEntryDTO.class).name())
                .isEqualTo("Of the first");
    }

    @Test
    @WithMentorUser
    void shouldLetAMemberReadButNotWrite() {
        var member = persistUser("mentor");
        var workspace = createWorkspace(
                "learn-member", "Member", "learn-member-org", AccountType.ORG, persistUser("learn-member-owner"));
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        var at = path(workspace);

        assertThat(list(at + "/competencies", CompetencyDTO[].class)).isEmpty();
        assertThat(list(at + "/material", LearningMaterialDTO[].class)).isEmpty();
        for (var hidden : List.of(
                "/entries",
                "/catalog",
                "/catalog/" + firstMaterial(),
                "/releases",
                "/entries/any-entry/draft",
                "/entries/any-entry/versions")) get(at + hidden, HttpStatus.FORBIDDEN);
        var keys = new ChangeKeysRequestDTO(List.of(), List.of());
        send(HttpMethod.PUT, at + "/competencies/order", keys, HttpStatus.FORBIDDEN);
        send(HttpMethod.PUT, at + "/entries/any-entry/material", keys, HttpStatus.FORBIDDEN);
        send(
                HttpMethod.PATCH,
                at + "/entries/any-entry",
                new UpdateCompetencyLookRequestDTO(null, null),
                HttpStatus.FORBIDDEN);
        send(HttpMethod.POST, at + "/entries", material(TESTS, "Mine"), HttpStatus.FORBIDDEN);
        send(
                HttpMethod.POST,
                at + "/catalog/" + firstMaterial(),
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
        assertThat(list(at + "/competencies", CompetencyDTO[].class))
                .extracting(
                        CompetencyDTO::key,
                        competency -> competency.material().stream()
                                .map(LearningRefDTO::key)
                                .toList())
                .containsExactlyElementsOf(offered.values().stream()
                        .filter(entry -> entry.kind() == LearningKind.COMPETENCY)
                        .map(entry -> tuple(entry.key(), entry.content().material()))
                        .toList());

        // What an admin deleted does not come back.
        var gone = firstMaterial();
        delete(at, gone, 1, null);
        install(workspace);
        get(at + "/entries/" + gone, HttpStatus.NOT_FOUND);
    }

    @Test
    @WithAdminUser
    void shouldTakeACompetencyWithItsMaterialAndLeaveAnOwnEntryAlone() {
        var at = learning("learn-take");
        var competency = catalog.offered().values().iterator().next();
        var material = competency.content().material();
        var own = material.getFirst();
        create(at, material(own, "Something else"));

        take(at, competency.key());
        take(at, competency.key());
        // The competency takes the place of the own entry in the count. The second request adds nothing.
        AuditedRequestCheck.acceptBulk(LearningAdoptionController.class, "take", material.size());
        AuditedRequestCheck.acceptUnchanged(LearningAdoptionController.class, "take");
        conflict(HttpMethod.POST, at + "/catalog/" + own, offeredText(at, own));
        send(
                HttpMethod.POST,
                at + "/catalog/no-such-entry",
                new TakeOfferedLearningRequestDTO("any"),
                HttpStatus.NOT_FOUND);

        assertThat(read(at + "/entries/" + competency.key(), LearningEntryDTO.class)
                        .material())
                .extracting(LearningRefDTO::key)
                .containsExactlyElementsOf(material.subList(1, material.size()));
        assertThat(list(at + "/catalog", CatalogItemDTO[].class))
                .filteredOn(item -> item.key().equals(competency.key()))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.taken()).isTrue();
                    assertThat(item.material().getFirst().keyInUse()).isTrue();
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
        var other = new LearningPictureDTO("another.svg", SVG);
        changeCatalog(
                entry.key(),
                new LearningContentDTO(
                        words.name(),
                        words.summary(),
                        words.page() + "\n\n![Another](another.svg)",
                        Stream.concat(words.pictures().stream(), Stream.of(other))
                                .toList()));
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
        var key = firstMaterial();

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
        var key = firstMaterial();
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

    /** The catalog gives the key of a deleted practice to a competency. */
    @Test
    @WithAdminUser
    void shouldNotTakeTheWordsOfAnEntryOfAnotherKind() {
        var at = learning("learn-kinds");
        addToCatalog(LearningKind.PRACTICE, words("A practice"));
        take(at, TESTS);
        send(HttpMethod.DELETE, catalogPath(TESTS) + "?tag=" + entry(TESTS).tag(), null, HttpStatus.NO_CONTENT);
        addToCatalog(LearningKind.COMPETENCY, new LearningContentDTO("A competency", "To learn.", null, List.of()));

        assertThat(releases(at)).isEmpty();
        assertThat(list(at + "/entries", ManagedLearningEntryDTO[].class))
                .singleElement()
                .satisfies(entry -> assertThat(entry.releaseOffered()).isFalse());
        conflict(HttpMethod.POST, at + "/catalog/" + TESTS, offeredText(at, TESTS));
    }

    /** An upgrade can drop an entry of the release that an admin had hidden, and its row stays. */
    @Test
    @WithAdminUser
    void shouldNotGiveANewEntryTheKindAndTheExclusionOfADroppedOne() {
        persistUser("admin");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO learning_catalog_entry(key,kind,position,excluded_at) VALUES (?,'COMPETENCY',3,now())",
                        TESTS);

        addToCatalog(LearningKind.PRACTICE, words("Small tests"));

        assertThat(catalog.offered().get(TESTS))
                .satisfies(entry -> assertThat(entry.kind()).isEqualTo(LearningKind.PRACTICE));
    }

    private void addToCatalog(LearningKind kind, LearningContentDTO words) {
        send(
                HttpMethod.PUT,
                catalogPath(TESTS),
                new SaveLearningCatalogEntryRequestDTO(kind, null, content(words)),
                HttpStatus.OK);
    }

    @Test
    @WithAdminUser
    void shouldLetAnInstanceAdminChangeTheCatalogAndGoBack() {
        persistUser("admin");
        var key = firstMaterial();
        var released = entry(key);
        assertThat(released.state()).isEqualTo(LearningCatalog.State.RELEASED);

        changeCatalog(key, words("Our words"));
        assertThat(entry(key).state()).isEqualTo(LearningCatalog.State.CHANGED_HERE);
        conflict(
                HttpMethod.PUT,
                catalogPath(key),
                new SaveLearningCatalogEntryRequestDTO(
                        released.kind(), released.tag(), content(words("From an old page"))));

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
        addToCatalog(LearningKind.PRACTICE, words("Small tests"));
        var competency = new CatalogContentDTO(
                new LearningContentDTO("Testing", "Show that it works.", null, List.of()),
                "TestTube",
                "amber",
                List.of(TESTS));
        send(
                HttpMethod.PUT,
                catalogPath(TESTING),
                new SaveLearningCatalogEntryRequestDTO(LearningKind.COMPETENCY, null, competency),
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
                List.of(new LearningPictureDTO("a-test.svg", SVG)));
    }

    private static CreateLearningEntryRequestDTO competency(String key) {
        return new CreateLearningEntryRequestDTO(
                key,
                LearningKind.COMPETENCY,
                "TestTube",
                "amber",
                List.of(),
                new LearningContentDTO(key, "What people learn.", null, List.of()));
    }

    private static CreateLearningEntryRequestDTO material(String key, String name, String... competencies) {
        return new CreateLearningEntryRequestDTO(
                key, LearningKind.PRACTICE, null, null, List.of(competencies), words(name));
    }

    private void create(String at, CreateLearningEntryRequestDTO request) {
        send(HttpMethod.POST, at + "/entries", request, HttpStatus.CREATED);
    }

    private LearningDraftDTO saveDraft(String at, String key, int revision, LearningContentDTO content) {
        return saveDraft(at, key, new SaveLearningDraftRequestDTO(revision, null, content));
    }

    private LearningDraftDTO startDraft(String at, String key, int currentVersion, LearningContentDTO content) {
        return saveDraft(at, key, new SaveLearningDraftRequestDTO(null, currentVersion, content));
    }

    private LearningDraftDTO saveDraft(String at, String key, SaveLearningDraftRequestDTO request) {
        return Objects.requireNonNull(exchange(HttpMethod.PUT, at + "/entries/" + key + "/draft", request)
                .expectStatus()
                .isOk()
                .expectBody(LearningDraftDTO.class)
                .returnResult()
                .getResponseBody());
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

    private void delete(String at, String key, @Nullable Integer currentVersion, @Nullable Integer draftRevision) {
        send(HttpMethod.DELETE, deletion(at, key, currentVersion, draftRevision), null, HttpStatus.NO_CONTENT);
    }

    private static String deletion(
            String at, String key, @Nullable Integer currentVersion, @Nullable Integer draftRevision) {
        return at + "/entries/" + key + "?"
                + (currentVersion == null ? "" : "currentVersion=" + currentVersion + "&")
                + (draftRevision == null ? "" : "draftRevision=" + draftRevision);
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

    private String firstMaterial() {
        return catalog.offered().values().iterator().next().content().material().getFirst();
    }

    private static String catalogPath(String key) {
        return "/admin/learning-catalog/entries/" + key;
    }

    private LearningCatalogEntryDTO entry(String key) {
        return read(catalogPath(key), LearningCatalogEntryDTO.class);
    }

    private List<String> competencies() {
        return list("/admin/learning-catalog/entries", LearningCatalogItemDTO[].class).stream()
                .filter(entry -> entry.kind() == LearningKind.COMPETENCY)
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
                new SaveLearningCatalogEntryRequestDTO(now.kind(), now.tag(), content(words)),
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
