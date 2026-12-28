package de.tum.cit.aet.hephaestus.practices.practice;

import static de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures.currentPins;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackBasis;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeFeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLocks;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewablePractices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class PracticeRepositoryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticePageFeedbackBasis page;

    @Autowired
    SqlStatementCounter statements;

    @Test
    void shouldReadThePracticePageWithTheSameNumberOfQueriesForTenAndOneHundredFiftyPractices() {
        var seed = create("page-cost");
        long workspace = seed.getWorkspaceId();
        Set<Long> ids = new HashSet<>();
        Set<Long> pins = new HashSet<>();
        long ten = 0;
        for (int i = 1; i <= 150; i++) {
            var row = practice(workspace, "page-cost-" + i, DefinitionTestFixtures.definition());
            ids.add(row.getId());
            pins.add(Objects.requireNonNull(row.getCurrentVersion().getId()));
            if (i != 10 && i != 150) continue;
            var read = statements.measure(() -> {
                assertThat(page.practicesById(workspace, ids)).hasSize(ids.size());
                assertThat(contract.versions(workspace, pins)).hasSize(pins.size());
                assertThat(feedbackPractices.feedbackContext(workspace, pins)).hasSize(pins.size());
                assertThat(contract.questionChangedAt(workspace, now(pins))).isEmpty();
                return ids.size();
            });
            assertThat(read.statements()).isPositive();
            if (i == 10) ten = read.statements();
            else assertThat(read.statements()).isEqualTo(ten);
        }
    }

    @Autowired
    PracticeRepository practices;

    @Autowired
    CatalogService catalog;

    @Autowired
    PracticeVersionRepository versionRows;

    @Autowired
    ReviewPracticeQueries queries;

    @Autowired
    ReviewablePractices reviewable;

    @Autowired
    Practices contract;

    @Autowired
    FeedbackPractices feedbackPractices;

    @Autowired
    ReviewDigests reviewDigests;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PracticeLocks locks;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    PracticeGroupRepository groups;

    @Autowired
    PracticeDrafts drafts;

    enum Read {
        PRACTICES,
        IN_USE,
        VERSIONS,
        BY_SLUG,
        GROUPS,
        MEANING_KEYS_AT,
        MEANINGS,
        QUESTION_CHANGED_AT
    }

    @ParameterizedTest
    @EnumSource(Read.class)
    void shouldOmitTheForeignWorkspaceFromEveryAnswer(Read read) {
        String suffix = read.name().toLowerCase(Locale.ROOT).replace('_', '-');
        long workspace = create("read-own-" + suffix).getWorkspaceId();
        var foreign = create("read-foreign-" + suffix);
        long foreignWorkspace = foreign.getWorkspaceId();
        long foreignId = foreign.getId();
        var initial = foreign.getCurrentVersion();
        long pin = Objects.requireNonNull(initial.getId());
        var group = new PracticeGroup();
        group.setWorkspaceId(foreignWorkspace);
        group.setSlug("foreign-group");
        group.setName("Foreign group");
        groups.saveAndFlush(group);
        versions.append(foreign, DefinitionTestFixtures.definition("New question", "Other criteria."), null);
        Instant changed = lastUse(foreignWorkspace, foreignId);

        switch (read) {
            case PRACTICES ->
                assertThat(contract.practices(workspace, Set.of(foreignId))).isEmpty();
            case IN_USE ->
                assertThat(contract.inUse(workspace))
                        .extracting(PresentPractice::id)
                        .doesNotContain(foreignId);
            case VERSIONS ->
                assertThat(contract.versions(workspace, Set.of(pin))).isEmpty();
            case BY_SLUG ->
                assertThat(contract.bySlug(workspace, foreign.getSlug(), null)).isEmpty();
            case GROUPS ->
                assertThat(contract.groups(workspace))
                        .extracting(PresentPractice.Group::slug)
                        .doesNotContain(group.getSlug());
            case MEANING_KEYS_AT ->
                assertThat(contract.meaningKeysAt(workspace, Set.of(foreignId), changed))
                        .isEmpty();
            case MEANINGS ->
                assertThat(contract.meanings(workspace, Set.of(foreignId)).keyOfVersion())
                        .isEmpty();
            case QUESTION_CHANGED_AT ->
                assertThat(contract.questionChangedAt(workspace, Set.of(new VersionAt(pin, initial.getCreatedAt()))))
                        .isEmpty();
        }
    }

    @Test
    void shouldOmitMissingAndForeignKeysWhenReviewsReadSeveralPractices() {
        var own = create("batch-own");
        var foreign = create("batch-foreign");
        long workspace = own.getWorkspaceId();
        long id = own.getId();
        long pin = Objects.requireNonNull(own.getCurrentVersion().getId());
        var ids = Set.of(id, foreign.getId(), -1L);
        long foreignPin = Objects.requireNonNull(foreign.getCurrentVersion().getId());
        var pins = Set.of(pin, foreignPin, -1L);
        assertThat(queries.inUseById(workspace, ids)).containsOnlyKeys(id);
        assertThat(contract.practices(workspace, ids)).containsOnlyKeys(id);
        assertThat(queries.versions(workspace, pins)).containsOnlyKeys(pin);
        assertThat(contract.versions(workspace, pins)).containsOnlyKeys(pin);
        assertThat(contract.inUse(workspace))
                .extracting(PresentPractice::id)
                .contains(id)
                .doesNotContain(foreign.getId());
        assertThat(currentPins(contract, workspace, pins)).containsExactly(pin);
        assertThat(queries.meaningKeysAt(workspace, ids, own.getCurrentVersion().getCreatedAt()))
                .containsOnlyKeys(id)
                .containsEntry(id, own.getCurrentVersion().getMeaningKey());
        assertThat(queries.forTrial(workspace, foreign.getId())).isEmpty();
        assertThat(queries.forTrial(workspace, -1)).isEmpty();
        versions.create(new PracticeVersionService.NewPractice(
                foreign.getWorkspaceId(),
                own.getSlug(),
                own.getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        assertThat(contract.bySlug(workspace, own.getSlug(), null)).containsExactly(id);
        assertThat(contract.bySlug(workspace, foreign.getSlug(), null)).isEmpty();
        assertThat(queries.idsInUse(workspace, Set.of(own.getSlug(), foreign.getSlug(), "missing")))
                .containsOnlyKeys(own.getSlug())
                .containsEntry(own.getSlug(), id);
    }

    @Test
    void shouldOmitForeignVersionsWhenReadingContents() {
        var own = create("contents-own");
        var foreign = create("contents-foreign");
        long workspace = own.getWorkspaceId();
        long pin = Objects.requireNonNull(own.getCurrentVersion().getId());
        long foreignPin = Objects.requireNonNull(foreign.getCurrentVersion().getId());

        var content = reviewable.contents(workspace, Set.of(pin, foreignPin));
        assertThat(content).containsOnlyKeys(pin);
        var version = Objects.requireNonNull(content.get(pin));
        assertThat(version.practiceId()).isEqualTo(own.getId());
        assertThat(version.name()).isEqualTo(DefinitionTestFixtures.definition().name());
        assertThat(version.criteria())
                .isEqualTo(DefinitionTestFixtures.definition().criteria());
    }

    @Test
    void shouldReturnNoContentsWhenOnlyAnUnknownVersionIsRequested() {
        var own = create("contents-unknown");
        assertThat(reviewable.contents(own.getWorkspaceId(), Set.of(-1L))).isEmpty();
    }

    @Test
    void shouldMarkAnUnknownItemKindWithoutEventsOrAboutAsUnsupported() {
        var own = create("contents-unknown-kind");
        long workspace = own.getWorkspaceId();
        var board = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "board",
                new ItemKind("design.board"),
                DefinitionTestFixtures.capturedBoard(),
                null,
                0,
                null));
        long pin = Objects.requireNonNull(board.getCurrentVersion().getId());
        // Simulate a practice stored when its item kind had a descriptor.
        transactions.executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update(
                    "UPDATE practice SET kind = ? WHERE workspace_id = ? AND id = ?",
                    "old.board",
                    workspace,
                    board.getId());
        });

        var content = Objects.requireNonNull(
                reviewable.contents(workspace, Set.of(pin)).get(pin));
        assertThat(content.about()).isNull();
        assertThat(content.unsupported().events()).isEmpty();
        assertThat(content.unsupported().about()).isNull();
        assertThat(content.unsupported().itemKind()).isTrue();
    }

    @Test
    void shouldOmitAnUnreadableHistoricalVersionWhenReadingContents() {
        var own = create("contents-historical");
        long workspace = own.getWorkspaceId();
        long pin = Objects.requireNonNull(own.getCurrentVersion().getId());
        long old = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, identity_key,
                    comparability_class)
                SELECT workspace_id, practice_id, 9, jsonb_set(definition, '{reviewOn}', '"gone"'),
                    identity_key, comparability_class
                FROM practice_version WHERE workspace_id = ? AND id = ? RETURNING id
                """, Long.class, workspace, pin));

        assertThat(reviewable.contents(workspace, Set.of(pin, old))).containsOnlyKeys(pin);
    }

    @Test
    void shouldFindAHiddenGroupOnlyInItsOwnWorkspaceWhenReviewsCheckAGroup() {
        var own = create("group-own");
        var foreign = create("group-foreign");
        long workspace = own.getWorkspaceId();
        var hidden = new PracticeGroup();
        hidden.setWorkspaceId(foreign.getWorkspaceId());
        hidden.setSlug("hidden-from-standings");
        hidden.setName("Hidden from standings");
        hidden.setShownToPeople(false);
        groups.saveAndFlush(hidden);
        long foreignWorkspace = foreign.getWorkspaceId();
        foreign.setGroup(hidden);
        practices.saveAndFlush(foreign);
        assertThat(contract.bySlug(foreignWorkspace, null, hidden.getSlug())).containsExactly(foreign.getId());
        assertThat(contract.bySlug(foreignWorkspace, foreign.getSlug(), hidden.getSlug()))
                .containsExactly(foreign.getId());
        assertThat(contract.bySlug(foreignWorkspace, foreign.getSlug(), "missing"))
                .isEmpty();
        assertThat(contract.bySlug(workspace, null, hidden.getSlug())).isEmpty();
        assertThat(contract.groups(foreignWorkspace))
                .contains(new PresentPractice.Group(hidden.getSlug(), hidden.getName(), 0, null, null, null, false));
        assertThat(contract.groups(workspace))
                .extracting(PresentPractice.Group::slug)
                .doesNotContain(hidden.getSlug());
    }

    @Test
    void shouldLeaveADraftOutOfEveryReadOfPracticesInUse() {
        var active = create("trial-scope");
        long workspace = active.getWorkspaceId();
        var group = new PracticeGroup();
        group.setWorkspaceId(active.getWorkspaceId());
        group.setSlug("trial-group");
        group.setName("Trial group");
        long groupId = Objects.requireNonNull(groups.saveAndFlush(group).getId());
        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "trial-only",
                active.getKind(),
                DefinitionTestFixtures.definition(),
                groupId,
                5,
                null,
                PracticeState.DRAFT,
                null));
        long id = draft.getId();
        String slug = draft.getSlug();
        long pin = Objects.requireNonNull(draft.getCurrentVersion().getId());

        assertThat(practices.findByWorkspaceId(workspace))
                .extracting(Practice::getId)
                .contains(active.getId())
                .doesNotContain(id);
        assertThat(practices.findByWorkspaceIdAndKind(workspace, draft.getKind()))
                .extracting(Practice::getId)
                .contains(active.getId())
                .doesNotContain(id);
        assertThat(practices.findAllForCatalog(workspace))
                .extracting(Practice::getId)
                .contains(active.getId())
                .doesNotContain(id);
        assertThat(practices.findByIdAndWorkspaceId(id, workspace)).isEmpty();
        assertThat(practices.findByWorkspaceIdAndIdIn(workspace, Set.of(id))).isEmpty();
        assertThat(practices.findByWorkspaceIdAndSlug(workspace, slug)).isEmpty();
        assertThat(practices.existsByWorkspaceIdAndSlug(workspace, slug)).isFalse();
        assertThat(practices.findByWorkspaceIdAndGroupIdOrderByPositionAsc(workspace, groupId))
                .isEmpty();
        assertThat(practices.findMaxPosition(workspace, groupId)).isEqualTo(-1);
        assertThat(practices.findMaxPositionWithDrafts(workspace, groupId)).isEqualTo(5);
        assertThat(queries.inUse(workspace)).extracting(PracticeFacts::id).doesNotContain(id);
        assertThat(queries.inUseForKind(workspace, draft.getKind()))
                .extracting(PracticeFacts::id)
                .doesNotContain(id);
        assertThat(queries.inUseById(workspace, Set.of(id))).isEmpty();
        assertThat(queries.idsInUse(workspace, Set.of(slug))).isEmpty();

        var trial = queries.forTrial(workspace, id).orElseThrow();
        assertThat(trial.current().id()).isEqualTo(pin);
        assertThat(queries.versions(workspace, Set.of(pin))).containsEntry(pin, trial.current());
        assertThat(contract.bySlug(workspace, slug, null)).containsExactly(id);
        assertThat(currentPins(contract, workspace, Set.of(pin))).containsExactly(pin);
        assertThat(contract.practices(workspace, Set.of(id))).containsOnlyKeys(id);
        assertThat(contract.inUse(workspace))
                .extracting(PresentPractice::id)
                .contains(active.getId())
                .doesNotContain(id);
        assertThat(practices.existsWithDraftsByWorkspaceIdAndSlug(workspace, slug))
                .isTrue();
        assertThat(drafts.find(workspace, slug))
                .get()
                .extracting(Practice::getId)
                .isEqualTo(id);
    }

    @Test
    void shouldKeepAStoppedPracticeInEveryReadOfPracticesInUse() {
        var stopped = create("stopped-scope");
        long workspace = stopped.getWorkspaceId();
        var group = new PracticeGroup();
        group.setWorkspaceId(stopped.getWorkspaceId());
        group.setSlug("stopped-group");
        group.setName("Stopped group");
        stopped.setGroup(groups.saveAndFlush(group));
        stopped.setPosition(4);
        var stoppedAt = Instant.parse("2026-01-01T00:00:00Z");
        stopped.stop(stoppedAt);
        stopped = practices.saveAndFlush(stopped);
        long groupId = Objects.requireNonNull(group.getId());
        long id = stopped.getId();
        String slug = stopped.getSlug();

        assertThat(practices.findByWorkspaceId(workspace))
                .extracting(Practice::getId)
                .contains(id);
        assertThat(practices.findByWorkspaceIdAndKind(workspace, stopped.getKind()))
                .extracting(Practice::getId)
                .contains(id);
        assertThat(practices.findAllForCatalog(workspace))
                .extracting(Practice::getId)
                .contains(id);
        assertThat(practices.findByIdAndWorkspaceId(id, workspace)).isPresent();
        assertThat(practices.findByWorkspaceIdAndIdIn(workspace, Set.of(id))).hasSize(1);
        assertThat(practices.findByWorkspaceIdAndSlug(workspace, slug)).isPresent();
        assertThat(practices.existsByWorkspaceIdAndSlug(workspace, slug)).isTrue();
        assertThat(practices.idsBySlug(workspace, Set.of(slug))).hasSize(1);
        assertThat(practices.findByWorkspaceIdAndGroupIdOrderByPositionAsc(workspace, groupId))
                .hasSize(1);
        assertThat(practices.findMaxPosition(workspace, groupId)).isEqualTo(4);

        var present =
                Objects.requireNonNull(contract.practices(workspace, Set.of(id)).get(id));
        assertThat(present.stopped()).isTrue();
        assertThat(present.stoppedSince(stoppedAt.plusSeconds(1))).isTrue();

        stopped.resume();
        practices.saveAndFlush(stopped);

        var resumed =
                Objects.requireNonNull(contract.practices(workspace, Set.of(id)).get(id));
        assertThat(resumed.stopped()).isFalse();
        assertThat(resumed.stoppedSince(stoppedAt)).isTrue();
        assertThat(resumed.stoppedSince(stoppedAt.plusSeconds(1))).isFalse();
    }

    @Test
    void shouldAnswerTheContractForManyIdsOfOneWorkspaceWithoutUnknownOrForeignOnes() {
        var own = create("contract-own");
        var foreign = create("contract-foreign");
        long workspace = own.getWorkspaceId();
        var group = new PracticeGroup();
        group.setWorkspaceId(own.getWorkspaceId());
        group.setSlug("contract-group");
        group.setName("Contract group");
        group.setPosition(3);
        own.setFeedbackMode(FeedbackMode.ON_REQUEST);
        own.setSendingDecided(true);
        own.setGroup(groups.saveAndFlush(group));
        own = practices.saveAndFlush(own);
        long id = own.getId();
        var first = own.getCurrentVersion();
        var proposed = versions.propose(
                own,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Proposed criteria."),
                null);
        var latest =
                versions.append(own, DefinitionTestFixtures.definition("Present title", "Updated criteria."), null);
        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "contract-draft",
                own.getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null,
                PracticeState.DRAFT,
                null));
        long draftId = draft.getId();
        long firstId = Objects.requireNonNull(first.getId());
        long proposedId = Objects.requireNonNull(proposed.getId());
        long latestId = Objects.requireNonNull(latest.getId());
        long draftVersionId = Objects.requireNonNull(draft.getCurrentVersion().getId());
        long foreignVersionId =
                Objects.requireNonNull(foreign.getCurrentVersion().getId());
        var practiceIds = Set.of(id, draftId, foreign.getId(), -1L);
        var versionIds = Set.of(firstId, proposedId, latestId, draftVersionId, foreignVersionId, -1L);

        var present = contract.practices(workspace, practiceIds);
        var checked = contract.versions(workspace, versionIds);

        assertThat(present).containsOnlyKeys(id, draftId);
        var practice = Objects.requireNonNull(present.get(id));
        assertThat(practice.slug()).isEqualTo("owned-contract-own");
        assertThat(practice.group())
                .isEqualTo(new PresentPractice.Group("contract-group", "Contract group", 3, null, null, null, true));
        assertThat(practice.inUse()).isTrue();
        assertThat(practice.kind()).isEqualTo(own.getKind().value());
        assertThat(practice.feedbackMode()).isEqualTo(PracticeFeedbackMode.ON_REQUEST);
        assertThat(practice.current().title()).isEqualTo("Present title");
        assertThat(practice.current()).isEqualTo(checked.get(latestId));
        var draftNow = Objects.requireNonNull(present.get(draftId));
        assertThat(draftNow.inUse()).isFalse();
        assertThat(draftNow.state()).isEqualTo("DRAFT");
        assertThat(practice.state()).isEqualTo("ACTIVE");
        assertThat(draftNow.group()).isNull();
        assertThat(draftNow.feedbackMode()).isEqualTo(PracticeFeedbackMode.NOT_DECIDED);
        assertThat(checked).containsOnlyKeys(firstId, proposedId, latestId, draftVersionId);
        var before = Objects.requireNonNull(checked.get(firstId));
        assertThat(before.practiceId()).isEqualTo(id);
        assertThat(before.practiceSlug()).isEqualTo("owned-contract-own");
        assertThat(before.number()).isEqualTo(1);
        assertThat(before.title()).isEqualTo("Describe the change");
        assertThat(before.meaningKey())
                .isEqualTo(versionRows.findById(firstId).orElseThrow().getMeaningKey());
        assertThat(before.about()).isEqualTo("AUTHOR");
        assertThat(before.whyItMatters()).isEqualTo("Makes the change clear.");
        assertThat(before.whatGoodLooksLike()).isEqualTo("The description explains the purpose.");
        assertThat(lastly(contract.questionChangedAt(workspace, now(versionIds))))
                .containsOnlyKeys(firstId, proposedId)
                .containsEntry(firstId, lastUse(workspace, id));
        assertThat(contract.practices(workspace, Set.of())).isEmpty();
        assertThat(contract.versions(workspace, Set.of())).isEmpty();
        assertThat(contract.questionChangedAt(workspace, Set.of())).isEmpty();
    }

    @Test
    void shouldAnswerForATimeWithTheVersionThatWasInUseThen() {
        var practice = create("used-again");
        long workspace = practice.getWorkspaceId();
        long id = practice.getId();
        var first = practice.getCurrentVersion();
        long firstId = Objects.requireNonNull(first.getId());
        var created = lastUse(workspace, id);
        var other = create("used-again-other");
        long otherWorkspace = other.getWorkspaceId();
        var namesake = practice(otherWorkspace, practice.getSlug(), DefinitionTestFixtures.definition());
        long foreignId = Objects.requireNonNull(namesake.getCurrentVersion().getId());
        versions.append(
                namesake,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Other criteria."),
                null);
        var second = versions.append(
                practice,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Other criteria."),
                null);
        var changed = lastUse(workspace, id);
        jdbc.update(
                "UPDATE practice SET current_version_id = ? WHERE id = ? AND workspace_id = ?", firstId, id, workspace);
        var back = lastUse(workspace, id);
        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "never-used",
                practice.getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null,
                PracticeState.DRAFT,
                null));

        var ids = Set.of(id, draft.getId(), namesake.getId());
        assertThat(created).isEqualTo(first.getCreatedAt());
        assertThat(contract.meaningKeysAt(workspace, ids, created.minusMillis(1)))
                .isEmpty();
        assertThat(contract.meaningKeysAt(workspace, ids, created)).containsOnly(Map.entry(id, first.getMeaningKey()));
        assertThat(contract.meaningKeysAt(workspace, ids, changed)).containsOnly(Map.entry(id, second.getMeaningKey()));
        assertThat(contract.meaningKeysAt(workspace, ids, back)).containsOnly(Map.entry(id, first.getMeaningKey()));
        long secondId = Objects.requireNonNull(second.getId());
        assertThat(lastly(contract.questionChangedAt(workspace, now(Set.of(firstId, secondId, foreignId)))))
                .as("the version in use again was not changed since")
                .containsOnly(Map.entry(secondId, back));
        var early = new VersionAt(firstId, created);
        assertThat(contract.questionChangedAt(workspace, Set.of(early))).containsOnly(Map.entry(early, changed));
    }

    private static Set<VersionAt> now(Set<Long> versionIds) {
        var at = Instant.now().plusSeconds(60);
        return versionIds.stream().map(version -> new VersionAt(version, at)).collect(Collectors.toSet());
    }

    private static Map<Long, Instant> lastly(Map<VersionAt, Instant> changes) {
        return changes.entrySet().stream()
                .collect(Collectors.toMap(change -> change.getKey().versionId(), Map.Entry::getValue));
    }

    private Instant lastUse(long workspaceId, long practiceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT used_at FROM practice_version_use WHERE workspace_id = ? AND practice_id = ?"
                                + " ORDER BY id DESC LIMIT 1",
                        Timestamp.class,
                        workspaceId,
                        practiceId))
                .toInstant();
    }

    @Test
    void shouldListTheAnswersOfTheContractBySlugAndNotById() {
        var last = create("order-z");
        long workspace = last.getWorkspaceId();
        var first =
                practice(workspace, "owned-order-a", DefinitionTestFixtures.definition("Second title", "Criteria."));
        var middle = practice(workspace, "owned-order-m", DefinitionTestFixtures.definition());
        var earlier = first.getCurrentVersion();
        var later = versions.append(first, DefinitionTestFixtures.definition("First title", "Other."), null);
        long lastVersion = Objects.requireNonNull(last.getCurrentVersion().getId());
        long middleVersion = Objects.requireNonNull(middle.getCurrentVersion().getId());
        long earlierId = Objects.requireNonNull(earlier.getId());
        long laterId = Objects.requireNonNull(later.getId());

        assertThat(contract.inUse(workspace))
                .extracting(PresentPractice::id)
                .containsExactly(first.getId(), middle.getId(), last.getId());
        assertThat(contract.practices(workspace, Set.of(last.getId(), first.getId(), middle.getId()))
                        .keySet())
                .containsExactly(first.getId(), middle.getId(), last.getId());
        assertThat(contract.versions(workspace, Set.of(lastVersion, earlierId, laterId, middleVersion))
                        .keySet())
                .as("by slug, then by title")
                .containsExactly(laterId, earlierId, middleVersion, lastVersion);
    }

    @Test
    void shouldFindPracticesOfOneWorkspaceByTheirSlugAndTheirGroup() {
        var own = create("matching-own");
        long workspace = own.getWorkspaceId();
        var group = new PracticeGroup();
        group.setWorkspaceId(own.getWorkspaceId());
        group.setSlug("matching-group");
        group.setName("Matching group");
        own.setGroup(groups.saveAndFlush(group));
        practices.saveAndFlush(own);
        var ungrouped = practice(workspace, "owned-matching-other", DefinitionTestFixtures.definition());
        var foreign = create("matching-foreign");
        long foreignWorkspace = foreign.getWorkspaceId();
        practice(foreignWorkspace, own.getSlug(), DefinitionTestFixtures.definition());

        assertThat(contract.bySlug(workspace, own.getSlug(), null)).containsExactly(own.getId());
        assertThat(contract.bySlug(workspace, null, "matching-group")).containsExactly(own.getId());
        assertThat(contract.bySlug(workspace, own.getSlug(), "matching-group")).containsExactly(own.getId());
        assertThat(contract.bySlug(workspace, ungrouped.getSlug(), "matching-group"))
                .isEmpty();
        assertThat(contract.bySlug(workspace, foreign.getSlug(), null)).isEmpty();
        assertThat(contract.bySlug(foreignWorkspace, null, "matching-group")).isEmpty();
        assertThat(contract.bySlug(workspace, null, null)).isEmpty();
    }

    @Test
    void shouldHoldOnlyAPracticeInUseOfTheWorkspaceAndOnlyInATransaction() {
        var own = create("hold-own");
        var foreign = create("hold-foreign");
        long workspace = own.getWorkspaceId();
        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "hold-draft",
                own.getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null,
                PracticeState.DRAFT,
                null));
        var stopped = practice(workspace, "hold-stopped", DefinitionTestFixtures.definition());
        stopped.stop(Instant.now());
        practices.saveAndFlush(stopped);

        transactions.executeWithoutResult(status -> {
            assertThat(locks.holdInUse(workspace, own.getId()))
                    .contains(new PracticeLocks.HeldPractice(own.getSlug(), "scm.pull_request"));
            assertThat(locks.holdInUse(workspace, stopped.getId()))
                    .as("a stopped practice is still in use")
                    .isPresent();
            assertThat(locks.holdInUse(workspace, draft.getId())).isEmpty();
            assertThat(locks.holdInUse(workspace, foreign.getId())).isEmpty();
            assertThat(locks.holdInUse(workspace, -1)).isEmpty();
        });
        assertThatThrownBy(() -> locks.holdInUse(workspace, own.getId()))
                .as("without a transaction the hold would end at once")
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private Practice practice(long workspaceId, String slug, PracticeDefinition definition) {
        return versions.create(new PracticeVersionService.NewPractice(
                workspaceId, slug, new ItemKind("scm.pull_request"), definition, null, 0, null));
    }

    private Practice create(String suffix) {
        var owner = persistUser("version-owner-" + suffix);
        var workspace = createWorkspace("version-" + suffix, "Versions", "version-org", AccountType.ORG, owner);
        return versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "owned-" + suffix,
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
    }

    @Test
    void shouldReadOnlyTheOwnedVersionAtTheRequestedTime() {
        var own = create("as-of-own");
        var foreign = create("as-of-foreign");
        var first = own.getCurrentVersion();
        var latest = versions.append(
                own,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Updated criteria."),
                null);
        long workspaceId = own.getWorkspaceId();
        var practiceIds = List.of(Objects.requireNonNull(own.getId()), Objects.requireNonNull(foreign.getId()));
        long firstVersionId = Objects.requireNonNull(first.getId());
        long latestVersionId = Objects.requireNonNull(latest.getId());
        long foreignVersionId =
                Objects.requireNonNull(foreign.getCurrentVersion().getId());
        var versionIds = List.of(firstVersionId, latestVersionId, foreignVersionId);

        assertThat(currentPins(contract, workspaceId, Set.copyOf(versionIds))).containsExactly(latestVersionId);
        assertThat(versionRows.findAt(workspaceId, practiceIds, first.getCreatedAt()))
                .extracting(v -> v.id())
                .containsExactly(firstVersionId);
        assertThat(versionRows.findAt(workspaceId, practiceIds, lastUse(workspaceId, own.getId())))
                .extracting(v -> v.id())
                .containsExactly(latestVersionId);
        assertThat(versionRows.findAt(
                        workspaceId, practiceIds, first.getCreatedAt().minusMillis(1)))
                .isEmpty();
    }

    @Test
    void shouldMatchAnOlderPinWhenTheReviewDigestIsUnchanged() {
        var practice = create("same-digest");
        long oldPin = Objects.requireNonNull(versions.append(practice, DefinitionTestFixtures.definition(), null)
                .getId());
        var next = versions.append(practice, DefinitionTestFixtures.definition(), null);
        long newPin = Objects.requireNonNull(next.getId());
        assertThat(currentPins(contract, practice.getWorkspaceId(), Set.of(oldPin, newPin)))
                .containsExactlyInAnyOrder(oldPin, newPin);
    }

    @Test
    void shouldKeepEarlierVersionsCurrentButNotReusableWhenOnlyTheCheckIsCorrected() {
        var practice = create("corrected");
        long workspaceId = practice.getWorkspaceId();
        long practiceId = practice.getId();
        long first = Objects.requireNonNull(practice.getCurrentVersion().getId());
        var other = create("corrected-other");
        var namesake = practice(other.getWorkspaceId(), practice.getSlug(), DefinitionTestFixtures.definition());
        long foreign = Objects.requireNonNull(namesake.getCurrentVersion().getId());
        var corrected = versions.append(
                practice,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Follow linked issues too."),
                null);
        long latest = Objects.requireNonNull(corrected.getId());
        assertThat(corrected.getMeaningKey()).isEqualTo(latest);
        assertThat(currentPins(contract, workspaceId, Set.of(first, latest))).containsExactly(latest);
        assertThat(lastly(contract.questionChangedAt(workspaceId, now(Set.of(first)))))
                .containsOnlyKeys(first);

        // The guard keeps the key of a version that was in use, so the test sets it past the guard.
        transactions.executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update(
                    "UPDATE practice_version SET meaning_key = ? WHERE id = ? AND workspace_id = ?",
                    first,
                    latest,
                    workspaceId);
        });

        assertThat(currentPins(contract, workspaceId, Set.of(first, latest, foreign)))
                .containsExactlyInAnyOrder(first, latest);
        assertThat(contract.meanings(workspaceId, Set.of(practiceId, namesake.getId()))
                        .keyOfVersion())
                .containsOnly(Map.entry(first, first), Map.entry(latest, first));
        assertThat(queries.meaningKeysAt(workspaceId, Set.of(practiceId), lastUse(workspaceId, practiceId)))
                .containsOnly(Map.entry(practiceId, first));
        assertThat(contract.questionChangedAt(workspaceId, now(Set.of(first)))).isEmpty();
        assertThat(reviewDigests.withSameDigest(workspaceId, latest)).containsExactly(latest);
        assertThat(reviewDigests.withSameDigest(workspaceId, first)).containsExactly(first);
        assertThat(reviewDigests.withSameDigest(workspaceId, foreign)).isEmpty();
    }

    @Test
    void shouldKeepAnOffPracticeInTheTenantKindQuery() {
        Practice practice = create("query");
        practice.setFeedbackMode(FeedbackMode.OFF);
        practices.saveAndFlush(practice);
        long workspace = practice.getWorkspaceId();
        assertThat(queries.inUse(workspace)).extracting(PracticeFacts::id).contains(practice.getId());
        assertThat(queries.inUseForKind(workspace, practice.getKind()))
                .extracting(PracticeFacts::id)
                .contains(practice.getId());
        assertThat(practices.findByWorkspaceIdAndKind(practice.getWorkspaceId(), practice.getKind()))
                .extracting(Practice::getId)
                .contains(practice.getId());
        assertThat(practices.findByWorkspaceIdAndKind(practice.getWorkspaceId() + 1, practice.getKind()))
                .isEmpty();
    }

    @Test
    void shouldReadOnlyOwnPracticesAndPositionsWhenAnotherWorkspaceHasPractices() {
        var own = create("tenant-own");
        var foreign = create("tenant-foreign");
        foreign.setPosition(7);
        practices.saveAndFlush(foreign);
        long workspaceId = own.getWorkspaceId();

        assertSoftly(softly -> {
            softly.assertThat(practices.findByWorkspaceId(workspaceId))
                    .extracting(Practice::getId)
                    .containsExactly(own.getId());
            softly.assertThat(practices.findAllForCatalog(workspaceId))
                    .extracting(Practice::getId)
                    .containsExactly(own.getId());
            softly.assertThat(practices.findByWorkspaceIdAndSlug(workspaceId, foreign.getSlug()))
                    .isEmpty();
            softly.assertThat(practices.existsByWorkspaceIdAndSlug(workspaceId, foreign.getSlug()))
                    .isFalse();
            softly.assertThat(practices.findWithDraftsByWorkspaceIdOrderBySlugAsc(workspaceId))
                    .extracting(Practice::getId)
                    .containsExactly(own.getId());
            softly.assertThat(practices.findWithDraftsByWorkspaceIdAndSlug(workspaceId, foreign.getSlug()))
                    .isEmpty();
            softly.assertThat(practices.existsWithDraftsByWorkspaceIdAndSlug(workspaceId, foreign.getSlug()))
                    .isFalse();
            softly.assertThat(practices.findMaxPosition(workspaceId, null)).isEqualTo(own.getPosition());
            softly.assertThat(practices.findMaxPositionWithDrafts(workspaceId, null))
                    .isEqualTo(own.getPosition());
        });
    }

    @Test
    void shouldOmitAnotherWorkspacesGroupWhenReadingMembersAndPositions() {
        var own = create("position-own");
        var foreign = create("position-foreign");
        var group = new PracticeGroup();
        group.setWorkspaceId(foreign.getWorkspaceId());
        group.setSlug("foreign-position");
        group.setName("Foreign position");
        group.setPosition(7);
        groups.saveAndFlush(group);
        foreign.setGroup(group);
        practices.saveAndFlush(foreign);
        long workspaceId = own.getWorkspaceId();
        long groupId = group.getId();

        assertSoftly(softly -> {
            softly.assertThat(groups.findMaxPosition(workspaceId)).isEqualTo(-1);
            softly.assertThat(groups.findByWorkspaceIdOrderByPositionAscNameAsc(workspaceId))
                    .isEmpty();
            softly.assertThat(groups.findByWorkspaceIdAndShownToPeopleTrueOrderByPositionAscNameAsc(workspaceId))
                    .isEmpty();
            softly.assertThat(groups.existsByWorkspaceIdAndSlug(workspaceId, group.getSlug()))
                    .isFalse();
            softly.assertThat(practices.membersWithDrafts(workspaceId, Set.of(groupId)))
                    .isEmpty();
            softly.assertThat(practices.findByWorkspaceIdAndGroupIdOrderByPositionAsc(workspaceId, groupId))
                    .isEmpty();
        });
    }

    @Test
    void shouldCountAWorkspaceOnceWhenItUsesSeveralPracticesFromTheSameOffer() {
        var active = create("catalog-count-active");
        var second = create("catalog-count-second");
        var duplicate =
                practice(active.getWorkspaceId(), "catalog-count-duplicate", DefinitionTestFixtures.definition());
        var suspended = create("catalog-count-suspended");
        create("catalog-count-different");
        var draftWorkspace = create("catalog-count-draft-workspace");
        var draft = versions.create(new PracticeVersionService.NewPractice(
                draftWorkspace.getWorkspaceId(),
                "catalog-count-draft",
                active.getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null,
                PracticeState.DRAFT,
                null));
        String offer = "catalog-count-offer";
        var adopted = List.of(active, second, duplicate, suspended, draft);
        adopted.forEach(practice -> {
            practice.setCatalogSlug(offer);
            practice.setCatalogBase(
                    new CatalogPracticeDocument(practice.getKind(), null, DefinitionTestFixtures.definition()));
        });
        practices.saveAllAndFlush(adopted);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended.getWorkspaceId());

        assertThat(catalog.countEligibleWorkspaces(offer)).isEqualTo(2);
        assertThat(catalog.countEligibleWorkspaces("catalog-count-no-offer")).isZero();
    }

    @Test
    void shouldScopePracticeAndVersionLookupsToTheOwningWorkspace() {
        var own = create("lookup-own");
        var foreign = create("lookup-foreign");
        var workspaceId = own.getWorkspaceId();
        var ownId = Objects.requireNonNull(own.getId());
        var foreignId = Objects.requireNonNull(foreign.getId());
        var versionId = Objects.requireNonNull(own.getCurrentVersion().getId());
        assertThat(practices.findByIdAndWorkspaceId(ownId, workspaceId)).isPresent();
        assertThat(practices.findByIdAndWorkspaceId(foreignId, workspaceId)).isEmpty();
        assertThat(practices.findByWorkspaceIdAndIdIn(workspaceId, List.of(ownId, foreignId)))
                .extracting(Practice::getId)
                .containsExactly(ownId);
        assertThat(versionRows.findByIdAndWorkspaceId(versionId, workspaceId)).isPresent();
        assertThat(versionRows.findByIdAndWorkspaceId(versionId, foreign.getWorkspaceId()))
                .isEmpty();
        assertThat(versionRows.findByWorkspaceIdAndPracticeIdAndProposedFalseOrderByNumberAsc(workspaceId, ownId))
                .extracting(version -> version.getId())
                .containsExactly(versionId);
        assertThat(versionRows.findByWorkspaceIdAndPracticeIdAndProposedFalseOrderByNumberAsc(workspaceId, foreignId))
                .isEmpty();
    }
}
