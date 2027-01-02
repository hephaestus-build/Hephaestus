package de.tum.cit.aet.hephaestus.learning.practice;

import static de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures.withCriteria;
import static de.tum.cit.aet.hephaestus.learning.version.PracticeContractFixtures.currentPins;
import static de.tum.cit.aet.hephaestus.learning.version.PracticePublication.Channel.MCP;
import static de.tum.cit.aet.hephaestus.learning.version.PracticePublication.Channel.WEB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChangeRefusedException.Reason;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChanges.Answered;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChanges.Check;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChanges.Draft;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChanges.Target;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeConflictDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SavePracticeDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.learning.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeFieldChangeDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;

class PracticeChangesIntegrationTest extends BaseIntegrationTest {
    private static final PracticeDefinition DEFINITION = DefinitionTestFixtures.definition();
    private static final ItemKind KIND = new ItemKind("github.pull_request");

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    PracticeChanges changes;

    @Autowired
    PracticeSizes sizes;

    @Autowired
    PracticeService service;

    @Autowired
    PracticeRemoval practiceRemoval;

    @Autowired
    PracticeDraftService drafts;

    @Autowired
    PracticeRepository practices;

    @Autowired
    PracticeVersionRepository versionRows;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    Practices meanings;

    @Autowired
    PracticeWorkflows workflows;

    @Autowired
    FeedbackPractices research;

    @Autowired
    PracticeWorkspacePurgeContributor purge;

    @Autowired
    WorkspacePurgeAdmission admission;

    @Autowired
    OwnerScope owners;

    @Autowired
    AccountRepository accounts;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    Scenario scenario;
    WorkspaceContext ctx;
    long workspace;
    String slug;
    long first;

    @BeforeEach
    void signIn() {
        scenario = data.scenario();
        workspace = scenario.workspace().getId();
        ctx = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        slug = scenario.practice().getSlug();
        first = id(scenario.practice().getCurrentVersion());
        signIn(Objects.requireNonNull(scenario.account().getId()));
    }

    private static void signIn(long account) {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(account))
                        .build()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldCorrectACheckWithAPackageKeepItsMeaningAndGoBack() {
        var folder = folder("names-issue", "Read once.");
        var saved = save(draft(slug, first, "Name the linked issue.", folder)).getFirst();
        long second = id(saved.version());
        assertThat(current()).isEqualTo(first);
        assertThat(saved.version().getWorkflow()).isNotNull();
        assertThat(id(save(draft(slug, first, "Name the linked issue.", folder))
                        .getFirst()
                        .version()))
                .as("the same save again")
                .isEqualTo(second);
        assertThat(drafts.proposals(ctx)).extracting(row -> row.versionId()).containsExactly(Long.toString(second));

        var answered = answered(slug, first, second, Expectation.SAME, " The example was wrong. ");
        assertRefused(Reason.NOT_TESTED, () -> changes.publish(ctx, List.of(answered), false, WEB));
        assertThatThrownBy(() -> changes.use(ctx, List.of(new Target(slug, first, second))))
                .hasMessage("Publish this version before you use it.");
        tested(saved.version());
        assertThat(drafts.proposals(ctx))
                .as("a trial of the package counts for the version that names it")
                .extracting(row -> row.trialState())
                .containsExactly(PracticeTrialState.ANSWERED);

        var published = changes.publish(ctx, List.of(answered), true, WEB).getFirst();
        assertThat(published.testState())
                .as("the confirmation does not hide the test")
                .isEqualTo(TestState.TESTED);
        assertThat(current()).as("a publication changes nothing in use").isEqualTo(first);
        for (var again : List.of(answered, answered(slug, first, second, Expectation.NEW, "Another reason.")))
            assertThat(changes.publish(ctx, List.of(again), false, MCP).getFirst())
                    .as("a repeated call returns what is stored")
                    .extracting(PracticeChanges.Published::testState, PracticeChanges.Published::expectation)
                    .containsExactly(TestState.TESTED, Expectation.SAME);
        assertThat(publication(second))
                .containsEntry("reason", "The example was wrong.")
                .containsEntry("channel", "WEB")
                .containsEntry("compared_version_id", first)
                .containsEntry("published_by_account_id", scenario.account().getId());

        assertThat(jdbc.queryForList(
                        "SELECT (new_value::jsonb ->> 'testState') || ' ' || (new_value::jsonb ->> 'expectation')"
                                + " || ' ' || (new_value LIKE '%example%') FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = 'PRACTICE_DEFINITION'"
                                + " AND 'published' = ANY(changed_keys)",
                        String.class, workspace))
                .as("one entry for the publication and none for its repeats, without the reason")
                .containsExactly("TESTED SAME false");

        var use = List.of(new Target(slug, first, second));
        changes.use(ctx, use);
        assertThat(current()).isEqualTo(second);
        assertThat(uses()).containsExactly(first, second);
        changes.use(ctx, use);
        assertThat(uses()).as("the same use again").containsExactly(first, second);
        assertThat(currentPins(meanings, workspace, Set.of(first, second))).containsExactlyInAnyOrder(first, second);
        assertThat(research.bundleMatches(workspace, Set.of(), Set.of(first, second))
                        .versions())
                .extracting(BundleMatch.ResearchVersion::id, BundleMatch.ResearchVersion::hasWorkflow)
                .containsExactlyInAnyOrder(tuple(first, false), tuple(second, true));
        assertThat(drafts.proposals(ctx)).isEmpty();
        assertThatThrownBy(() -> drafts.dismissProposal(ctx, second)).isInstanceOf(InvalidInputException.class);

        changes.use(ctx, List.of(new Target(slug, second, first)));
        assertThat(current()).isEqualTo(first);
        assertThat(uses()).containsExactly(first, second, first);
        var history = presenter.history(practice(slug));
        assertThat(history)
                .extracting(version -> version.id())
                .containsExactly(Long.toString(first), Long.toString(second));
        assertThat(history.getFirst().changed())
                .isEqualTo(history.getLast().changed())
                .isNotEmpty();
        assertThat(presenter.present(workspace, practice(slug)).currentVersion().changed())
                .as("the current version is compared with the one in use before it")
                .isEqualTo(history.getFirst().changed());
        long legacy = id(savedAndUsedBefore(second));
        assertThat(changes.publish(ctx, List.of(answered(slug, first, legacy, Expectation.NEW, "x")), false, WEB))
                .extracting(PracticeChanges.Published::testState, PracticeChanges.Published::expectation)
                .containsExactly(tuple(TestState.NOT_TESTED, null));
        assertThat(publications(legacy)).isZero();
    }

    /** The version was in use and has no publication, as each version from before this table. */
    private PracticeVersion savedAndUsedBefore(long notThis) {
        var legacy = versions.append(practice(slug), withCriteria(DEFINITION, "From before."), null);
        jdbc.update(
                "UPDATE practice SET current_version_id = ? WHERE workspace_id = ? AND slug = ?",
                first,
                workspace,
                slug);
        assertThat(id(legacy)).isNotEqualTo(notThis);
        return legacy;
    }

    @Test
    void shouldGiveAnotherExpectationItsOwnMeaning() {
        long second = correction(slug, first, "Name the issue.", Expectation.SAME);
        changes.use(ctx, List.of(new Target(slug, first, second)));
        long third = correction(slug, second, "Name the epic.", Expectation.NEW);
        changes.use(ctx, List.of(new Target(slug, second, third)));

        assertThat(keys(first, second, third)).containsExactly(first, first, third);
        assertThat(currentPins(meanings, workspace, Set.of(first, second, third)))
                .containsExactly(third);
    }

    @Test
    void shouldKeepTheAnswerOfAPublicationWhenAnEditChangesOnlyWhatStandsBesideTheCheck() {
        var packaged = save(new Draft(
                        slug,
                        first,
                        new CatalogPracticeDocument(PracticeKind.of(KIND), null, DEFINITION),
                        folder("names-issue", "Read once.")))
                .getFirst();
        long second = id(packaged.version());
        publishedUntested(answered(slug, first, second, Expectation.NEW, "The package reads the linked issue."));
        changes.use(ctx, List.of(new Target(slug, first, second)));

        long third = id(versions.append(
                practice(slug),
                DefinitionTestFixtures.withCommentAtPlace(DEFINITION, !DEFINITION.commentAtPlace()),
                null));

        assertThat(keys(first, second, third)).containsExactly(first, second, second);
        assertThat(currentPins(meanings, workspace, Set.of(first, second, third)))
                .containsExactlyInAnyOrder(second, third);
    }

    @Test
    void shouldGiveAReturningDefinitionTheMeaningThatItsNewPublicationNames() {
        long second = correction(slug, first, "Name the issue.", Expectation.NEW);
        changes.use(ctx, List.of(new Target(slug, first, second)));
        long returned =
                saved(second, DefinitionTestFixtures.withCommentAtPlace(DEFINITION, !DEFINITION.commentAtPlace()));
        assertThat(keys(returned)).as("before the answer").containsExactly(first);
        publishedUntested(answered(slug, second, returned, Expectation.NEW, "We expect the issue again."));
        changes.use(ctx, List.of(new Target(slug, second, returned)));

        long edited = id(versions.append(practice(slug), DEFINITION, null));

        assertThat(keys(first, second, returned, edited)).containsExactly(first, second, returned, returned);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jsonb_set(definition, '{reviewOn}', '\"gone\"')",
                "jsonb_set(definition, '{reads,sources,0,source}', '\"outline.documents\"')"
            })
    void shouldNotBringBackAVersionThatThisReleaseCannotRun(String stored) {
        long old = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO practice_version(workspace_id, practice_id, number, definition) SELECT workspace_id, practice_id, 9, "
                        + stored
                        + " FROM practice_version"
                        + " WHERE id = ? AND workspace_id = ? RETURNING id",
                Long.class,
                first,
                workspace));
        // A previous release used this version. The current database can refuse it before the service sees it.
        jdbc.update(
                "INSERT INTO practice_version_use(workspace_id, practice_id, practice_version_id, used_at)"
                        + " SELECT workspace_id, practice_id, id, created_at FROM practice_version"
                        + " WHERE id = ? AND workspace_id = ?",
                old,
                workspace);

        var facts =
                Objects.requireNonNull(meanings.versions(workspace, Set.of(old)).get(old));
        assertThat(facts.id()).isEqualTo(old);
        assertThat(facts.number()).isEqualTo(9);
        assertRefused(Reason.CANNOT_RUN, () -> changes.use(ctx, List.of(new Target(slug, first, old))));
        assertRefused(
                Reason.CANNOT_RUN,
                () -> publishedUntested(answered(slug, first, old, Expectation.NEW, "We ask more.")));
        assertThat(current()).isEqualTo(first);
    }

    @Test
    void shouldListAChangeOfAPracticeInUseUntilItsFirstUse() {
        long second = saved(first, withCriteria(DEFINITION, "Name the issue."));
        assertThat(drafts.proposals(ctx)).extracting(row -> row.versionId()).containsExactly(Long.toString(second));

        publishedUntested(answered(slug, first, second, Expectation.SAME, "The example was wrong."));
        assertThat(drafts.proposals(ctx)).extracting(row -> row.versionId()).containsExactly(Long.toString(second));

        changes.use(ctx, List.of(new Target(slug, first, second)));
        assertThat(drafts.proposals(ctx)).isEmpty();
    }

    @Test
    void shouldSayWhyAVersionWithAScriptCannotRunAndStartThePracticeOnlyWithANewVersion() {
        long stopped = scriptedAfter(first);
        assertRefused(Reason.CANNOT_RUN, () -> changes.use(ctx, List.of(new Target(slug, first, stopped))));
        assertRefused(
                Reason.CANNOT_RUN,
                () -> publishedUntested(answered(slug, first, stopped, Expectation.NEW, "We ask more.")));

        jdbc.update(
                "UPDATE practice SET current_version_id = ?, state = 'STOPPED', stopped_at = now()"
                        + " WHERE workspace_id = ? AND slug = ?",
                stopped,
                workspace,
                slug);
        assertRefused(Reason.CANNOT_RUN, () -> service.setState(ctx, slug, PracticeState.ACTIVE));
        assertThat(practice(slug).getState()).isEqualTo(PracticeState.STOPPED);
        assertThat(presenter.history(practice(slug)))
                .extracting(version -> Objects.requireNonNull(version.status()).blockedReason())
                .containsExactly(
                        "This version uses a script, and workflows replaced practice scripts. Save new instructions or a"
                                + " workflow, then publish and use that version. If the practice is stopped, resume it after that.",
                        null);

        // An edit of another field sends the stored script back, as a draft or as the whole definition.
        var edited = DefinitionTestFixtures.authoring(
                DefinitionTestFixtures.withScript(withCriteria(DEFINITION, "Name the issue."), "export default {};"));
        assertThatThrownBy(() -> drafts.save(
                        ctx,
                        slug,
                        new SavePracticeDraftRequestDTO(
                                Long.toString(stopped), null, null, edited, null, null, null, null)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("Practice scripts are now workflows.");
        assertThatThrownBy(() -> service.updatePractice(
                        ctx, slug, new UpdatePracticeRequestDTO(edited, Long.toString(stopped), null)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageStartingWith("Practice scripts are now workflows.");

        long corrected = Long.parseLong(drafts.save(
                        ctx,
                        slug,
                        new SavePracticeDraftRequestDTO(
                                Long.toString(stopped), null, null, null, "Name the issue.", null, null, null))
                .getFirst()
                .versionId());
        assertThat(versionRows.findByIdAndWorkspaceId(corrected, workspace))
                .hasValueSatisfying(version ->
                        assertThat(versions.definitionOf(version).script()).isNull());
        publishedUntested(answered(slug, stopped, corrected, Expectation.NEW, "A reason."));
        changes.use(ctx, List.of(new Target(slug, stopped, corrected)));
        service.setState(ctx, slug, PracticeState.ACTIVE);
        assertThat(practice(slug).getState()).isEqualTo(PracticeState.ACTIVE);
    }

    @Test
    void shouldNotStartADraftWhoseVersionHasAScript() {
        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "stopped-draft",
                PracticeKind.of(KIND),
                DEFINITION,
                null,
                0,
                null,
                PracticeState.DRAFT,
                null));
        long stopped = scriptedAfter(id(draft.getCurrentVersion()));
        jdbc.update(
                "UPDATE practice SET current_version_id = ? WHERE workspace_id = ? AND slug = ?",
                stopped,
                workspace,
                "stopped-draft");

        assertRefused(Reason.CANNOT_RUN, () -> service.activate(ctx, "stopped-draft", Long.toString(stopped)));

        assertThat(practice("stopped-draft").getState()).isEqualTo(PracticeState.DRAFT);
    }

    @Test
    void shouldKeepTheMeaningWhenOnlyTheReviewerChangesAndComesBack() {
        long second = correction(slug, first, "Name the issue.", Expectation.NEW);
        changes.use(ctx, List.of(new Target(slug, first, second)));
        var criteria = withCriteria(DEFINITION, "Name the issue.");
        long nobody = saved(second, DefinitionTestFixtures.reviewedBy(criteria, ReviewedByKind.NOBODY));
        var published = changes.publish(ctx, List.of(answered(slug, second, nobody, null, null)), false, WEB)
                .getFirst();
        assertThat(published.testState()).isEqualTo(TestState.NOT_NEEDED);
        changes.use(ctx, List.of(new Target(slug, second, nobody)));
        long back = saved(nobody, DefinitionTestFixtures.withCommentAtPlace(criteria, false));
        changes.publish(ctx, List.of(answered(slug, nobody, back, null, null)), false, WEB);

        assertThat(keys(second, nobody, back)).containsExactly(second, nobody, second);
    }

    @Test
    void shouldChangeAllPracticesOrNoneAndNameEachStaleOne() {
        long other = id(created("says-how-to-verify").getCurrentVersion());
        long second = correction(slug, first, "Name the issue.", Expectation.SAME);
        var stale = catchThrowableOfType(
                StalePracticesException.class,
                () -> save(
                        draft(slug, first, "Name the epic.", null),
                        draft("says-how-to-verify", other + 1, "Say how.", null)));
        assertThat(stale.conflicts())
                .containsExactly(new PracticeConflictDTO(
                        "says-how-to-verify", Long.toString(other + 1), Long.toString(other), null, List.of()));
        assertThat(drafts.proposals(ctx)).extracting(row -> row.versionId()).containsExactly(Long.toString(second));
        assertThat(jdbc.queryForList(
                        "SELECT id FROM practice_version WHERE workspace_id = ? AND practice_id = ? ORDER BY number",
                        Long.class,
                        workspace,
                        scenario.practice().getId()))
                .containsExactly(first, second);

        long otherSecond = id(save(draft("says-how-to-verify", other, "Say how.", null))
                .getFirst()
                .version());
        assertRefused(
                Reason.NOT_PUBLISHED,
                () -> changes.use(
                        ctx,
                        List.of(
                                new Target(slug, first, second),
                                new Target("says-how-to-verify", other, otherSecond))));
        assertThat(current()).isEqualTo(first);
        long third =
                id(save(draft(slug, first, "Name the epic.", null)).getFirst().version());
        assertRefused(
                Reason.EXPECTATION_MISSING,
                () -> publishedUntested(
                        answered(slug, first, third, Expectation.SAME, "A typo."),
                        answered("says-how-to-verify", other, otherSecond, null, null)));
        assertThat(publications(third)).isZero();

        publishedUntested(answered("says-how-to-verify", other, otherSecond, Expectation.SAME, "A typo."));
        var unused = catchThrowableOfType(
                StalePracticesException.class,
                () -> changes.use(
                        ctx,
                        List.of(
                                new Target(slug, second, second),
                                new Target("says-how-to-verify", otherSecond, otherSecond))));
        assertThat(unused.conflicts())
                .extracting(PracticeConflictDTO::practiceSlug, PracticeConflictDTO::currentVersionId)
                .containsExactly(tuple(slug, Long.toString(first)), tuple("says-how-to-verify", Long.toString(other)));
        assertThat(unused.conflicts())
                .allSatisfy(conflict -> assertThat(conflict.changed())
                        .extracting(PracticeFieldChangeDTO::field)
                        .containsExactly("CRITERIA"));
        assertThat(current()).isEqualTo(first);
        changes.use(
                ctx, List.of(new Target(slug, first, second), new Target("says-how-to-verify", other, otherSecond)));
        assertThat(current()).isEqualTo(second);
        assertThat(id(practice("says-how-to-verify").getCurrentVersion())).isEqualTo(otherSecond);
        assertThatThrownBy(() -> changes.use(ctx, List.of())).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() ->
                        changes.use(ctx, List.of(new Target(slug, second, first), new Target(slug, second, second))))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void shouldStartADraftPracticeInModeOffWithItsNewestPublishedVersion() {
        var before = save(draft("verify", null, "Say how to verify.", folder("verify", "Read once.")))
                .getFirst();
        long draftId = id(before.version());
        assertThat(id(save(draft("verify", null, "Say how to verify.", folder("verify", "Read once.")))
                        .getFirst()
                        .version()))
                .isEqualTo(draftId);
        assertRefused(Reason.EXPECTED_VERSION_MISSING, () -> save(draft("verify", null, "Say more.", null)));
        assertThatThrownBy(() -> service.activate(ctx, "verify", null))
                .hasMessage("Publish this practice first. A workflow package checks it.");
        publishedUntested(answered("verify", draftId, draftId, null, null));
        long newest = id(save(draft("verify", draftId, "Say how to verify it.", null))
                .getFirst()
                .version());
        assertThat(practice("verify").getCurrentVersion().getWorkflow())
                .as("a folder without a package removes it")
                .isNull();
        assertRefused(
                Reason.NOT_THE_NEWEST_DRAFT, () -> changes.use(ctx, List.of(new Target("verify", newest, draftId))));
        publishedUntested(answered("verify", newest, newest, null, null));

        changes.use(ctx, List.of(new Target("verify", newest, newest)));

        var started = practice("verify");
        assertThat(started.getState()).isEqualTo(PracticeState.ACTIVE);
        assertThat(started.getFeedbackMode()).isEqualTo(FeedbackMode.OFF);
        assertThat(jdbc.queryForList(
                        "SELECT practice_version_id FROM practice_version_use WHERE workspace_id = ? AND practice_id = ?",
                        Long.class,
                        workspace,
                        started.getId()))
                .containsExactly(newest);
    }

    @Test
    void shouldGiveOneCheckOfAPackageToOnePracticeOnly() {
        long other = id(created("says-how-to-verify").getCurrentVersion());
        var folder = folder("names-issue", "Read once.");
        var saved = save(
                draft(slug, first, "Name the issue.", folder), draft("says-how-to-verify", other, "Say how.", folder));
        long second = id(saved.getFirst().version());
        long otherSecond = id(saved.getLast().version());
        var pin = Objects.requireNonNull(saved.getFirst().version().getWorkflow());
        assertThat(saved.getLast().version().getWorkflow()).isEqualTo(pin);
        assertThat(workflows.files(workspace, pin.workflowVersionId()))
                .isEqualTo(folder.folder().files());
        publishedUntested(
                answered(slug, first, second, Expectation.SAME, "A package."),
                answered("says-how-to-verify", other, otherSecond, Expectation.SAME, "A package."));
        var mine = new Target(slug, first, second);
        var theirs = new Target("says-how-to-verify", other, otherSecond);
        assertRefused(Reason.CHECK_IN_USE, () -> changes.use(ctx, List.of(mine, theirs)));
        changes.use(ctx, List.of(mine));
        assertThatThrownBy(() -> changes.use(ctx, List.of(theirs)))
                .hasMessageContaining("The practice " + slug + " uses the same check");

        long own = id(save(draft(
                        "says-how-to-verify",
                        other,
                        "Say how.",
                        new Check.Stored(new WorkflowPin(pin.workflowVersionId(), "verify"))))
                .getFirst()
                .version());
        publishedUntested(answered("says-how-to-verify", other, own, Expectation.SAME, "A package."));
        changes.use(ctx, List.of(new Target("says-how-to-verify", other, own)));
        assertThat(id(practice("says-how-to-verify").getCurrentVersion())).isEqualTo(own);
    }

    @Test
    void shouldNeverReachAVersionOfAnotherWorkspaceOrPractice() {
        var other = data.inAnotherWorkspace(scenario);
        long foreign = id(other.practice().getCurrentVersion());
        long neighbour = id(created("says-how-to-verify").getCurrentVersion());
        for (long unknown : List.of(foreign, neighbour)) {
            assertThatThrownBy(() -> changes.use(ctx, List.of(new Target(slug, first, unknown))))
                    .isInstanceOf(EntityNotFoundException.class);
            assertThatThrownBy(() -> publishedUntested(answered(slug, first, unknown, Expectation.SAME, "x")))
                    .isInstanceOf(EntityNotFoundException.class);
        }
        long second = correction(slug, first, "Name the issue.", Expectation.SAME);
        assertThat(publications(second)).isOne();
        assertThatThrownBy(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM practice_version_publication WHERE practice_version_id = ?",
                        Long.class,
                        second))
                .as("nothing without a bound workspace")
                .hasStackTraceContaining("no workspace is bound");
        assertThat(publications(other.workspace().getId(), second)).isZero();
    }

    /** The purge of a personal space runs while its account is bound, and no policy shows the publications to it. */
    @Test
    void shouldPurgeThePublicationsOfOneWorkspaceUnderTheBindingOfAPerson() {
        long gone = correction(slug, first, "Name the issue.", Expectation.SAME);
        transactions.executeWithoutResult(ignored -> {
            owners.ofJob(Objects.requireNonNull(scenario.account().getId()));
            admission.admitWorkspacePurge(workspace);
            purge.deleteWorkspaceData(workspace);
        });
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM practice_version_publication WHERE practice_version_id = ?",
                                Long.class,
                                gone))
                .isZero();
    }

    @Test
    void shouldLoseAPublicationWithItsVersionOrPracticeAndKeepItWithoutTheAccount() {
        long second = correction(slug, first, "Name the issue.", Expectation.SAME);
        changes.use(ctx, List.of(new Target(slug, first, second)));
        long third = correction(slug, second, "Name the linked issue.", Expectation.SAME);
        changes.use(ctx, List.of(new Target(slug, second, third)));
        long fourth = correction(slug, third, "Name the epic.", Expectation.NEW);
        long account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Leaver")).getId());
        signIn(account);
        long practice = Objects.requireNonNull(created("says-how-to-verify").getId());
        long other = correction(
                "says-how-to-verify",
                id(practice("says-how-to-verify").getCurrentVersion()),
                "Say how.",
                Expectation.SAME);
        signIn(Objects.requireNonNull(scenario.account().getId()));
        var owner = PostgreSQLTestContainer.ownerJdbc();

        assertThatThrownBy(() -> owner.update("DELETE FROM workspace WHERE id = ?", workspace))
                .isInstanceOf(DataIntegrityViolationException.class);
        owner.update("DELETE FROM account WHERE id = ?", account);
        assertThat(owner.queryForMap(
                        "SELECT published_by_account_id, reason FROM practice_version_publication"
                                + " WHERE practice_version_id = ?",
                        other))
                .containsEntry("published_by_account_id", null)
                .containsEntry("reason", "A reason.");
        var read = presenter.present(workspace, service.getPractice(ctx, "says-how-to-verify"));
        practiceRemoval.deletePractice(ctx, "says-how-to-verify", EntityTagPrecondition.parse(read.etag()));
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM practice_version_publication WHERE practice_id = ?",
                        Long.class,
                        practice))
                .isZero();

        owner.update("DELETE FROM practice_version WHERE id = ?", second);
        assertThat(publications(second)).isZero();
        assertThat(publications(third)).as("it was compared with that version").isZero();
        assertThat(publications(fourth)).isOne();
        assertThat(keys(third)).as("the key is a value").containsExactly(first);
    }

    @Test
    void shouldRefuseThePublicationOfAnAccountThatIsBeingErased() {
        long second =
                id(save(draft(slug, first, "Name the issue.", null)).getFirst().version());
        long leaver = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Leaver")).getId());
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", leaver);
        signIn(leaver);
        assertThatThrownBy(() -> changes.publish(
                        ctx, List.of(answered(slug, first, second, Expectation.SAME, "A reason.")), true, WEB))
                .isInstanceOf(AccessForbiddenException.class);
        assertThat(publications(second)).isZero();
    }

    @Test
    void shouldKeepOneAnswerWhenTwoAdminsPublishAtOnce() throws Exception {
        long second =
                id(save(draft(slug, first, "Name the issue.", null)).getFirst().version());
        long another = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Another admin")).getId());
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var answers = Map.of(
                            Objects.requireNonNull(scenario.account().getId()),
                            Expectation.SAME,
                            another,
                            Expectation.NEW)
                    .entrySet()
                    .stream()
                    .map(admin -> threads.submit(OrganizationJobs.captureCall(() -> {
                        signIn(admin.getKey());
                        try {
                            start.await();
                            return changes.publish(
                                            ctx,
                                            List.of(answered(slug, first, second, admin.getValue(), "A reason.")),
                                            true,
                                            WEB)
                                    .getFirst()
                                    .expectation();
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                    })))
                    .toList();
            start.countDown();
            var stored = answers.getFirst().get();
            assertThat(answers.getLast().get())
                    .as("both admins read the stored answer")
                    .isEqualTo(stored);
            assertThat(keys(second)).containsExactly(stored == Expectation.SAME ? first : second);
        }
        assertThat(publications(second)).isOne();
    }

    @Test
    void shouldRefuseAnExpectationWithoutAComparedVersionEvenWhenNoTestIsNeeded() {
        long version = id(save(draft(slug, first, "Name the linked issue.", null))
                .getFirst()
                .version());
        assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> {
                    owners.ofWorkspaceJob(workspace);
                    jdbc.update("""
                    INSERT INTO practice_version_publication
                        (practice_version_id, workspace_id, practice_id, published_at, channel, test_state, expectation, reason)
                    SELECT id, workspace_id, practice_id, now(), 'WEB', 'NOT_NEEDED', 'NEW', 'A different check.'
                    FROM practice_version WHERE workspace_id = ? AND id = ?
                    """, workspace, version);
                }))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ck_practice_version_publication_answer");
    }

    /** The guard is the last line: nothing but the publication of a new version sets a key. */
    @Test
    void shouldLetTheDatabaseChangeAKeyOnlyBeforeThePublicationAndInsideThePractice() {
        long neighbour = id(created("says-how-to-verify").getCurrentVersion());
        long draft =
                id(save(draft(slug, first, "Name the issue.", null)).getFirst().version());
        assertThatThrownBy(() -> setKey(null, draft, first)).hasStackTraceContaining("no workspace is bound");
        assertThatThrownBy(() -> setKey(workspace, draft, neighbour)).hasStackTraceContaining("only the publication");
        assertThatThrownBy(() -> setKey(workspace, first, draft)).hasStackTraceContaining("only the publication");
        assertThatThrownBy(() -> setKey(workspace, draft, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(setKey(workspace, draft, first)).isOne();
        assertThat(setKey(workspace, draft, draft)).isOne();
        publishedUntested(answered(slug, first, draft, Expectation.SAME, "A typo."));
        assertThatThrownBy(() -> setKey(workspace, draft, draft)).hasStackTraceContaining("only the publication");
        assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> {
                    owners.ofWorkspaceJob(workspace);
                    jdbc.update(
                            "UPDATE practice_version_publication SET reason = 'Other' WHERE practice_version_id = ?",
                            draft);
                }))
                .hasStackTraceContaining("publications of practice versions are immutable");
    }

    @Test
    void shouldListThePracticesThatNoSaveWouldTake() {
        assertThat(sizes.tooLarge(ctx)).isEmpty();
        // As a row from before the limit.
        long large = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition)
                SELECT workspace_id, practice_id, 2, jsonb_set(definition, '{criteria}', to_jsonb(repeat('a', 800000)))
                FROM practice_version WHERE workspace_id = ? AND id = ? RETURNING id
                """, Long.class, workspace, first));
        jdbc.update(
                "UPDATE practice SET current_version_id = ? WHERE workspace_id = ? AND slug = ?",
                large,
                workspace,
                slug);
        assertThat(sizes.tooLarge(ctx)).singleElement().satisfies(row -> {
            assertThat(row.practiceSlug()).isEqualTo(slug);
            assertThat(row.sizeBytes()).isGreaterThan(800_000);
        });
    }

    private int setKey(@Nullable Long bound, long version, @Nullable Long key) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            if (bound != null) owners.ofWorkspaceJob(bound);
            return jdbc.update("UPDATE practice_version SET meaning_key = ? WHERE id = ?", key, version);
        }));
    }

    /** A copy of this version as a release before workflows stored it with a script. */
    private long scriptedAfter(long version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO practice_version(workspace_id, practice_id, number, definition) SELECT workspace_id, practice_id, 9,"
                        + " jsonb_set(definition, '{script}', '\"export default {};\"') FROM practice_version"
                        + " WHERE id = ? AND workspace_id = ? RETURNING id",
                Long.class,
                version,
                workspace));
    }

    private void assertRefused(Reason reason, Runnable change) {
        assertThat(catchThrowableOfType(PracticeChangeRefusedException.class, change::run)
                        .reason())
                .isEqualTo(reason);
    }

    private List<PracticeChanges.Saved> save(Draft... selection) {
        return changes.save(ctx, List.of(selection));
    }

    private long saved(long expected, PracticeDefinition definition) {
        return id(save(new Draft(
                        slug, expected, new CatalogPracticeDocument(PracticeKind.of(KIND), null, definition), null))
                .getFirst()
                .version());
    }

    /** Saved and published without a test, and not in use yet. */
    private long correction(String practice, long expected, String criteria, Expectation expectation) {
        long version =
                id(save(draft(practice, expected, criteria, null)).getFirst().version());
        publishedUntested(answered(practice, expected, version, expectation, "A reason."));
        return version;
    }

    private void publishedUntested(Answered... selection) {
        assertThat(changes.publish(ctx, List.of(selection), true, WEB))
                .extracting(PracticeChanges.Published::testState)
                .containsOnly(TestState.NOT_TESTED);
    }

    private static Draft draft(String practice, @Nullable Long expected, String criteria, @Nullable Check check) {
        return new Draft(
                practice,
                expected,
                new CatalogPracticeDocument(PracticeKind.of(KIND), null, withCriteria(DEFINITION, criteria)),
                check);
    }

    private static Check.Packaged folder(String practice, String prompt) {
        return new Check.Packaged(
                new FolderWorkflow("hand-off", practice, DefinitionTestFixtures.workflowFiles(prompt)));
    }

    private static Answered answered(
            String practice, long expected, long version, @Nullable Expectation expectation, @Nullable String reason) {
        return new Answered(new Target(practice, expected, version), expectation, reason);
    }

    /** A trial of exactly this version that ended with an accepted answer. */
    private void tested(PracticeVersion version) {
        var practice = practice(slug);
        practice.setCurrentVersion(version);
        var trial = admissions
                .pending(
                        new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item()),
                        Instant.now(),
                        null,
                        "item-version-" + UUID.randomUUID(),
                        ReviewOrigin.TRIAL)
                .review()
                .getId();
        jdbc.update(
                "UPDATE review SET status='COMPLETE', completed_at=now() WHERE workspace_id=? AND id=?",
                workspace,
                trial);
        jdbc.update("UPDATE review_practice SET status='DONE' WHERE workspace_id=? AND review_id=?", workspace, trial);
    }

    private Practice created(String practice) {
        return versions.create(new PracticeVersionService.NewPractice(
                workspace, practice, PracticeKind.of(KIND), DEFINITION, null, 1, null));
    }

    private Practice practice(String practice) {
        return practices.findWithDraftsByWorkspaceIdAndSlug(workspace, practice).orElseThrow();
    }

    private long current() {
        return id(practice(slug).getCurrentVersion());
    }

    private List<Long> uses() {
        return versionRows.findUses(workspace, scenario.practice().getId());
    }

    private List<Long> keys(Long... ids) {
        return List.of(ids).stream()
                .map(version -> versionRows.findById(version).orElseThrow().getMeaningKey())
                .toList();
    }

    private Map<String, @Nullable Object> publication(long version) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            owners.ofWorkspaceJob(workspace);
            return jdbc.queryForMap(
                    "SELECT * FROM practice_version_publication WHERE practice_version_id = ?", version);
        }));
    }

    private long publications(long version) {
        return publications(workspace, version);
    }

    private long publications(long bound, long version) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            owners.ofWorkspaceJob(bound);
            return jdbc.queryForObject(
                    "SELECT count(*) FROM practice_version_publication WHERE practice_version_id = ?",
                    Long.class,
                    version);
        }));
    }

    private static long id(PracticeVersion version) {
        return Objects.requireNonNull(version.getId());
    }
}
