package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionRequiredException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.AcceptPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeInputDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseFieldDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseTargetDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PreviewPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChangeRefusedException;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.StalePracticesException;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublication.Channel;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublications;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.StoredScripts;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class PracticeReleaseServiceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    CatalogService catalog;

    @Autowired
    CatalogCustomizationService customization;

    @Autowired
    PracticeReviewDigest digest;

    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticePublications publications;

    @Autowired
    PracticeService service;

    @Autowired
    PracticeReleaseService releases;

    @Autowired
    PracticeCatalogInstallationManager installer;

    @Autowired
    PracticeRepository practices;

    @Autowired
    PracticeVersionRepository history;

    @Autowired
    JsonMapper mapper;

    @Test
    @WithAdminUser
    void shouldHideAndRefuseResetWhenTheCatalogExcludesAPractice() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-excluded", "Release", "excluded-org", AccountType.ORG, owner);
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
        long ws = workspace.getId();
        installer.install(ws);
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var practice = service.getPractice(ctx, source.slug());
        var target = target(practice);
        var preview = releases.previewReset(ctx, source.slug());
        customization.setExcluded(CatalogEntryType.PRACTICE, source.slug(), true, tag(source.etag()));
        try {
            var origin = presenter
                    .present(ws, service.getPractice(ctx, source.slug()))
                    .catalogOrigin();
            assertThat(origin.state()).isEqualTo(CatalogEntryState.NO_LONGER_SHIPPED);
            assertThat(origin.offeredDigest()).isNull();
            assertThatThrownBy(() -> releases.previewReset(ctx, source.slug()))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage("This practice is no longer offered in the catalog.");
            assertThatThrownBy(() -> releases.reset(ctx, target, tag(preview.etag()), Channel.WEB))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage("This practice is no longer offered in the catalog.");
        } finally {
            var excluded = catalog.practice(source.slug());
            customization.setExcluded(CatalogEntryType.PRACTICE, source.slug(), false, tag(excluded.etag()));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @WithAdminUser
    void shouldShowTheSamePackageLossInPreviewAndHistory(boolean reset, @Autowired WorkflowVersionService packages) {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-package", "Release", "package-org", AccountType.ORG, owner);
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
        long ws = workspace.getId();
        installer.install(ws);
        var source = catalog.effectiveCatalog().installablePractices().stream()
                .filter(offer -> offer.effective().workflow() == null
                        && offer.effective().definition().scan() == null)
                .findFirst()
                .orElseThrow();
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var practice = service.getPractice(ctx, source.slug());
        var definition = versions.definitionOf(practice.getCurrentVersion());
        var files = new HashMap<>(DefinitionTestFixtures.workflowFiles(
                "Keep this text private.", practice.getKind().value()));
        files.put("lib/check.ts", "export {};\n");
        long first = packages.save(ws, "hand-off", files, null);
        versions.appendWithWorkflow(practice, definition, new WorkflowPin(first, "names-issue"), null);
        files.remove("lib/check.ts");
        files.put("prompts/check.md", "Keep this change private.");
        files.put("lib/next.ts", "export {};\n");
        long second = packages.save(ws, "hand-off", files, null);
        versions.appendWithWorkflow(practice, definition, new WorkflowPin(second, "names-issue"), null);
        assertThat(presenter.present(ws, practice).catalogOrigin().state()).isEqualTo(CatalogEntryState.EDITED_HERE);
        assertThat(presenter.viewCurrent(practice).packageChanges()).isNull();
        if (!reset) {
            customization.updatePractice(
                    source.slug(),
                    new CatalogPracticeUpdateDTO(
                            practice.getKind().value(), source.effective().groupSlug(),
                            DefinitionTestFixtures.authoring(
                                            DefinitionTestFixtures.rename(definition, "New catalog name")),
                                    source.position()),
                    EntityTagPrecondition.parse(EntityTagPrecondition.format(source.etag())));
        }
        var choices = reset
                ? Map.<PracticeDefinitionField, PracticeReleaseChoice>of()
                : Map.of(PracticeDefinitionField.NAME, PracticeReleaseChoice.OFFERED);
        var target = target(practice);
        var preview = releases.preview(
                ctx,
                source.slug(),
                new PreviewPracticeReleaseRequestDTO(choices, PracticeReleaseChoice.OFFERED, List.of(target), reset));
        assertThat(preview.testState()).isEqualTo(TestState.NOT_NEEDED);
        var loss = Objects.requireNonNull(preview.packageChanges());
        assertThat(Objects.requireNonNull(loss.before()).version()).isEqualTo(2);
        assertThat(loss.after()).isNull();
        assertThat(loss.removed()).containsExactly("lib/next.ts", "prompts/check.md", "workflow.json", "workflow.ts");
        assertThat(mapper.writeValueAsString(preview)).doesNotContain("Keep this change private.");
        if (!reset) {
            var pending = releases.get(ctx, source.slug(), false);
            assertThat(pending.workflowChoice()).isEqualTo(PracticeReleaseChoice.CURRENT);
            assertThat(pending.packageChanges()).isNull();
            assertThat(pending.etag()).isNotEqualTo(preview.etag());
        }
        var tag = EntityTagPrecondition.parse(EntityTagPrecondition.format(preview.etag()));
        var saved = reset
                ? releases.reset(ctx, target, tag, Channel.WEB)
                : releases.accept(
                                ctx,
                                source.slug(),
                                tag,
                                new AcceptPracticeReleaseRequestDTO(
                                        choices, PracticeReleaseChoice.OFFERED, List.of(target), false),
                                Channel.WEB)
                        .getFirst();
        assertPublication(saved, target, TestState.NOT_NEEDED);
        var entries = presenter.history(saved);
        assertThat(entries.getFirst().packageChanges()).isEqualTo(loss);
        var edit = Objects.requireNonNull(entries.get(1).packageChanges());
        assertThat(edit.added()).containsExactly("lib/next.ts");
        assertThat(edit.changed()).containsExactly("prompts/check.md");
        assertThat(edit.removed()).containsExactly("lib/check.ts");
        assertThat(Objects.requireNonNull(entries.get(2).packageChanges()).added())
                .containsExactly("lib/check.ts", "prompts/check.md", "workflow.json", "workflow.ts");
        assertThat(mapper.writeValueAsString(entries))
                .doesNotContain("Keep this text private.", "Keep this change private.");
    }

    @ParameterizedTest
    @EnumSource(Expectation.class)
    @WithAdminUser
    void shouldAppendAnAcceptedCatalogVersionAndPreserveThePinnedDefinitionAndMode(Expectation expectation) {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-accept", "Release", "accept-org", AccountType.ORG, owner);
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
        installer.install(workspace.getId());
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var practice = service.setFeedbackMode(ctx, source.slug(), FeedbackMode.OFF, null);
        var pinned = practice.getCurrentVersion();
        var recordedDefinition = versions.definitionOf(pinned);
        var offeredDefinition = DefinitionTestFixtures.withCriteria(
                DefinitionTestFixtures.rename(recordedDefinition, "Accepted catalog name"),
                "Each change states its purpose and its verified result.");
        customization.updatePractice(
                source.slug(),
                new CatalogPracticeUpdateDTO(
                        source.effective().kind().value(),
                        source.effective().groupSlug(),
                        DefinitionTestFixtures.authoring(offeredDefinition),
                        source.position()),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(source.etag())));
        var offered = catalog.practice(source.slug()).effective().definition();
        assertThat(offered).isEqualTo(offeredDefinition);
        var proposal = releases.get(ctx, source.slug(), false);
        assertThat(proposal.testState()).isEqualTo(TestState.NOT_NEEDED);
        assertThat(proposal.offeredDigest())
                .isEqualTo(digest.of(offered))
                .isNotEqualTo(digest.of(recordedDefinition))
                .isNotEqualTo(proposal.etag());
        var originalTarget = target(practice, expectation);
        var accepted = releases.accept(
                        ctx,
                        source.slug(),
                        EntityTagPrecondition.parse(EntityTagPrecondition.format(proposal.etag())),
                        new AcceptPracticeReleaseRequestDTO(
                                Map.of(
                                        PracticeDefinitionField.NAME,
                                        PracticeReleaseChoice.OFFERED,
                                        PracticeDefinitionField.CRITERIA,
                                        PracticeReleaseChoice.OFFERED),
                                PracticeReleaseChoice.OFFERED,
                                List.of(originalTarget),
                                false),
                        Channel.WEB)
                .getFirst();
        var current = service.getPractice(ctx, source.slug());
        assertPublication(current, originalTarget, TestState.NOT_NEEDED);
        assertThat(accepted.getCurrentVersion().getId()).isNotEqualTo(pinned.getId());
        assertThat(current.getCurrentVersion().getId())
                .isEqualTo(accepted.getCurrentVersion().getId());
        assertThat(current.getCurrentVersion().getNumber()).isEqualTo(pinned.getNumber() + 1);
        assertThat(versions.definitionOf(current.getCurrentVersion())).isEqualTo(offered);
        assertThat(current.getCatalogBase())
                .isEqualTo(catalog.practice(source.slug()).effective());
        assertThat(versions.definitionOf(pinned)).isEqualTo(recordedDefinition);
        assertThat(current.getFeedbackMode()).isEqualTo(FeedbackMode.OFF);
        // An accepted edit of the criteria keeps the catalog identity and starts a new comparability class.
        assertThat(pinned.getIdentityKey()).isEqualTo("software-engineering/" + source.slug());
        assertThat(pinned.getComparabilityClass()).isEqualTo(digest.of(recordedDefinition));
        assertThat(current.getCurrentVersion().getIdentityKey()).isEqualTo(pinned.getIdentityKey());
        assertThat(current.getCurrentVersion().getComparabilityClass())
                .isEqualTo(digest.of(offered))
                .isNotEqualTo(pinned.getComparabilityClass());
        assertThat(presenter.present(workspace.getId(), current).portable()).isTrue();
        assertThat(presenter.history(current)).hasSize(2);
        assertThat(releases.list(ctx, false))
                .noneMatch(release -> release.practiceSlug().equals(source.slug()));
    }

    @Test
    @WithAdminUser
    void shouldKeepLocalDefinitionWhenDecliningAnInstanceOffer() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-decline", "Release", "release-org", AccountType.ORG, owner);
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
        installer.install(workspace.getId());
        var source = catalog.effectiveCatalog().installablePractices().stream()
                .filter(offer -> offer.effective().groupSlug() != null)
                .findFirst()
                .orElseThrow();
        var existing = service.getPractice(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), source.slug());
        var first = existing.getCurrentVersion();
        var changed = DefinitionTestFixtures.rename(source.effective().definition(), "Updated catalog name");
        customization.updatePractice(
                source.slug(),
                new CatalogPracticeUpdateDTO(
                        source.effective().kind().value(),
                        source.effective().groupSlug(),
                        DefinitionTestFixtures.authoring(changed),
                        source.position()),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(source.etag())));
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        service.setFeedbackMode(ctx, source.slug(), FeedbackMode.OFF, null);
        var proposal = releases.get(ctx, source.slug(), false);
        releases.decline(
                ctx, source.slug(), tag(proposal.etag()), target(existing).expectedVersionId());
        var reloaded = service.getPractice(ctx, source.slug());
        assertThat(reloaded.getCurrentVersion().getId()).isEqualTo(first.getId());
        assertThat(reloaded.getCatalogBase())
                .isEqualTo(catalog.practice(source.slug()).effective());
        assertThat(releases.list(ctx, false))
                .noneMatch(release -> release.practiceSlug().equals(source.slug()));
        service.movePractice(ctx, source.slug(), null, 0);
        assertThat(service.getPractice(ctx, source.slug()).getGroup()).isNull();
        var reopened = releases.get(ctx, source.slug(), true);
        assertThat(reopened.pending()).isFalse();
        assertThat(reopened.etag()).isNotEqualTo(proposal.etag());
        assertThat(releases.list(ctx, true)).contains(reopened);
        assertThat(reopened.current()).isEqualTo(source.effective().definition());
        var target = target(reloaded);
        var resetPreview = releases.preview(
                ctx,
                source.slug(),
                new PreviewPracticeReleaseRequestDTO(Map.of(), PracticeReleaseChoice.OFFERED, List.of(target), true));
        assertThatThrownBy(() -> releases.reset(ctx, target, null, Channel.WEB))
                .isInstanceOf(PreconditionRequiredException.class);
        assertThatThrownBy(() -> releases.reset(ctx, target, tag(reopened.etag()), Channel.WEB))
                .isInstanceOf(PreconditionFailedException.class);
        var reset = releases.reset(ctx, target, tag(resetPreview.etag()), Channel.WEB);
        assertThat(reset.getCurrentVersion().getId()).isNotEqualTo(first.getId());
        assertThat(versions.definitionOf(reset.getCurrentVersion()))
                .isEqualTo(catalog.practice(source.slug()).effective().definition())
                .isEqualTo(changed);
        // A reset to the catalog keeps the practice's catalog key.
        assertThat(reset.getCurrentVersion().getIdentityKey())
                .isEqualTo(first.getIdentityKey())
                .isEqualTo("software-engineering/" + source.slug());
        assertThat(versions.definitionOf(first)).isEqualTo(source.effective().definition());
        assertThat(presenter.history(reset)).hasSize(2);
        assertThat(Objects.requireNonNull(reset.getGroup()).getSlug())
                .isEqualTo(source.effective().groupSlug());
        assertThat(reset.getFeedbackMode()).isEqualTo(FeedbackMode.OFF);
    }

    /**
     * Before this release an edit moved the pin of a catalog copy to 3.1.0, and the bundled catalog still pins 3.0.0.
     * The pin alone is no edit and no offer, and a reset or an accepted release keeps it, so the results stay current.
     */
    @Test
    @WithAdminUser
    void shouldKeepTheMovedPinOfAnEditedCopyWhenItIsResetOrTakesARelease() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-moved-pin", "Release", "moved-pin-org", AccountType.ORG, owner);
        signIn(owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        var bundled = source.effective().definition();
        assertThat(bundled.reads().contract()).isEqualTo(ClasspathSourceCatalogRegistry.EARLIER_VERSIONS.getFirst());
        var onCurrent = DefinitionTestFixtures.onCurrentContract(bundled);
        var practice = service.getPractice(ctx, source.slug());
        movePin(practice, onCurrent);

        var origin = presenter.present(workspace.getId(), practice).catalogOrigin();
        assertThat(origin.state()).isEqualTo(CatalogEntryState.FROM_HEPHAESTUS);
        assertThat(origin.localEdits()).isEmpty();
        var unchanged = releases.preview(
                ctx,
                source.slug(),
                new PreviewPracticeReleaseRequestDTO(
                        Map.of(), PracticeReleaseChoice.OFFERED, List.of(target(practice)), true));
        assertThat(unchanged.fields()).isEmpty();
        assertThat(unchanged.offered()).isEqualTo(onCurrent);

        var reset = releases.reset(ctx, target(practice), tag(unchanged.etag()), Channel.WEB);
        assertThat(versions.definitionOf(reset.getCurrentVersion())).isEqualTo(onCurrent);

        var renamed = DefinitionTestFixtures.withLineNotes(bundled, !bundled.lineNotes());
        customization.updatePractice(
                source.slug(),
                new CatalogPracticeUpdateDTO(
                        source.effective().kind().value(),
                        source.effective().groupSlug(),
                        DefinitionTestFixtures.authoring(renamed),
                        source.position()),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(source.etag())));
        var offer = releases.get(ctx, source.slug(), false);
        assertThat(offer.fields())
                .extracting(PracticeReleaseFieldDTO::field)
                .containsExactly(PracticeDefinitionField.LINE_NOTES);
        var accepted = releases.accept(
                        ctx,
                        source.slug(),
                        EntityTagPrecondition.parse(EntityTagPrecondition.format(offer.etag())),
                        new AcceptPracticeReleaseRequestDTO(
                                Map.of(PracticeDefinitionField.LINE_NOTES, PracticeReleaseChoice.OFFERED),
                                PracticeReleaseChoice.OFFERED,
                                List.of(target(practice)),
                                false),
                        Channel.WEB)
                .getFirst();

        assertThat(versions.definitionOf(accepted.getCurrentVersion()))
                .isEqualTo(DefinitionTestFixtures.onCurrentContract(renamed));
        assertThat(digest.of(accepted.getCurrentVersion().getDefinition())).isEqualTo(digest.of(onCurrent));
        assertThat(releases.list(ctx, false))
                .noneMatch(release -> release.practiceSlug().equals(source.slug()));
    }

    /** Stores the current version as an earlier release saved it. */
    private void movePin(Practice practice, PracticeDefinition definition) {
        var number = practice.getCurrentVersion().getNumber() + 1;
        var before = practice.getCurrentVersion();
        var moved = history.saveAndFlush(new PracticeVersion(
                practice,
                number,
                mapper.valueToTree(definition),
                null,
                false,
                Objects.requireNonNull(before.getIdentityKey()),
                digest.of(definition),
                before.getWorkflow()));
        practice.setCurrentVersion(moved);
        practices.saveAndFlush(practice);
    }

    @Test
    @WithAdminUser
    void shouldRequireConfirmationOnlyForAMixedCheckAndMatchOnlyTheShippedFiles(
            @Autowired FeedbackPractices research, @Autowired WorkflowVersionService packages) {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-mixed", "Release", "mixed-org", AccountType.ORG, owner);
        signIn(owner);
        long ws = workspace.getId();
        installer.install(ws);
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var source = catalog.effectiveCatalog().installablePractices().stream()
                .filter(offer -> offer.effective().workflow() != null)
                .findFirst()
                .orElseThrow();
        var practice = service.getPractice(ctx, source.slug());
        var original = practice.getCurrentVersion();
        var folder = Objects.requireNonNull(source.effective().workflow());
        var definition = source.effective().definition();
        var files = new HashMap<>(folder.files());
        files.put("lib/local.ts", "export {};\n");
        long local = packages.save(ws, folder.key(), files, null);
        var edited = versions.appendWithWorkflow(practice, definition, new WorkflowPin(local, folder.practice()), null);
        var matches = research.bundleMatches(
                ws,
                Set.of(practice.getId()),
                Set.of(Objects.requireNonNull(original.getId()), Objects.requireNonNull(edited.getId())));
        assertThat(matches.versions())
                .hasSize(2)
                .allSatisfy(version -> assertThat(matches.sameCriteria(version, source.slug()))
                        .isEqualTo(Objects.equals(original.getId(), version.id())));
        var target = target(practice);
        var choices = Map.of(PracticeDefinitionField.CRITERIA, PracticeReleaseChoice.OFFERED);
        var changed = DefinitionTestFixtures.withCriteria(definition, "Check the change against the issue.");
        customization.updatePractice(
                source.slug(),
                new CatalogPracticeUpdateDTO(
                        practice.getKind().value(),
                        source.effective().groupSlug(),
                        DefinitionTestFixtures.authoring(changed),
                        source.position()),
                tag(source.etag()));
        var preview = releases.preview(
                ctx,
                source.slug(),
                new PreviewPracticeReleaseRequestDTO(choices, PracticeReleaseChoice.CURRENT, List.of(target), false));
        assertThat(preview.mixed()).isTrue();
        assertThat(preview.testState()).isEqualTo(TestState.NOT_TESTED);
        assertThat(preview.needsExpectation()).isTrue();
        var exact = releases.preview(
                ctx,
                source.slug(),
                new PreviewPracticeReleaseRequestDTO(choices, PracticeReleaseChoice.OFFERED, List.of(target), false));
        assertThat(exact.mixed()).isFalse();
        assertThat(exact.testState()).isEqualTo(TestState.NOT_NEEDED);
        assertThat(Objects.requireNonNull(exact.packageChanges()).removed()).containsExactly("lib/local.ts");
        assertThatThrownBy(() -> releases.accept(
                        ctx,
                        source.slug(),
                        tag(exact.etag()),
                        new AcceptPracticeReleaseRequestDTO(
                                choices, PracticeReleaseChoice.CURRENT, List.of(target), true),
                        Channel.WEB))
                .isInstanceOf(PreconditionFailedException.class);
        assertThatThrownBy(() -> releases.accept(
                        ctx,
                        source.slug(),
                        tag(preview.etag()),
                        new AcceptPracticeReleaseRequestDTO(
                                choices, PracticeReleaseChoice.CURRENT, List.of(target), false),
                        Channel.WEB))
                .isInstanceOf(PracticeChangeRefusedException.class);
        assertThat(practice.getCurrentVersion()).isEqualTo(edited);
        var saved = releases.accept(
                        ctx,
                        source.slug(),
                        tag(preview.etag()),
                        new AcceptPracticeReleaseRequestDTO(
                                choices, PracticeReleaseChoice.CURRENT, List.of(target), true),
                        Channel.WEB)
                .getFirst();
        assertPublication(saved, target, TestState.NOT_TESTED);
        assertThat(saved.getCurrentVersion().getWorkflow()).isEqualTo(edited.getWorkflow());
        assertThat(versions.definitionOf(saved.getCurrentVersion())).isEqualTo(changed);
        assertThatThrownBy(() -> releases.decline(ctx, source.slug(), tag(preview.etag()), target.expectedVersionId()))
                .isInstanceOf(StalePracticesException.class);
    }

    /** The update left the script on the version, and the catalog offers the workflow that replaces it. */
    @Test
    @WithAdminUser
    void shouldReplaceAStoredScriptOnlyWithTheProposedWorkflow(
            @Autowired JdbcTemplate jdbc, @Autowired TransactionTemplate transactions) {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-stopped", "Release", "stopped-org", AccountType.ORG, owner);
        signIn(owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var source = catalog.effectiveCatalog().installablePractices().stream()
                .filter(offer -> offer.effective().workflow() != null)
                .findFirst()
                .orElseThrow();
        var slug = source.slug();
        var target = target(service.getPractice(ctx, slug));
        StoredScripts.store(
                jdbc,
                transactions,
                workspace.getId(),
                Long.parseLong(target.expectedVersionId()),
                "export default {};");
        var choices = Map.of(PracticeDefinitionField.SCRIPT, PracticeReleaseChoice.CURRENT);

        var kept = releases.preview(
                ctx,
                slug,
                new PreviewPracticeReleaseRequestDTO(choices, PracticeReleaseChoice.CURRENT, List.of(target), false));
        assertThat(kept.targets())
                .singleElement()
                .satisfies(row -> assertThat(row.blockedReason()).contains("practice scripts are now workflows"));
        assertThatThrownBy(() -> releases.accept(
                        ctx,
                        slug,
                        tag(kept.etag()),
                        new AcceptPracticeReleaseRequestDTO(
                                choices, PracticeReleaseChoice.CURRENT, List.of(target), true),
                        Channel.WEB))
                .isInstanceOf(PracticeChangeRefusedException.class);

        var replaced = releases.preview(
                ctx,
                slug,
                new PreviewPracticeReleaseRequestDTO(choices, PracticeReleaseChoice.OFFERED, List.of(target), false));
        assertThat(replaced.targets())
                .singleElement()
                .satisfies(row -> assertThat(row.blockedReason()).isNull());
        var saved = releases.accept(
                        ctx,
                        slug,
                        tag(replaced.etag()),
                        new AcceptPracticeReleaseRequestDTO(
                                choices, PracticeReleaseChoice.OFFERED, List.of(target), false),
                        Channel.WEB)
                .getFirst();
        assertThat(versions.definitionOf(saved.getCurrentVersion()))
                .isEqualTo(source.effective().definition());
        assertThat(saved.getCurrentVersion().getWorkflow()).isNotNull();
    }

    /** The upgrade stops a practice whose script it cannot convert. A reset to a text-only offer is the way out. */
    @Test
    @WithAdminUser
    void shouldResumeAStoppedScriptedPracticeAfterAResetToATextOnlyOffer(
            @Autowired JdbcTemplate jdbc, @Autowired TransactionTemplate transactions) {
        var owner = persistUser("admin");
        var workspace = createWorkspace("release-reset", "Release", "reset-org", AccountType.ORG, owner);
        signIn(owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var source = catalog.effectiveCatalog().installablePractices().stream()
                .filter(offer -> offer.effective().workflow() == null)
                .findFirst()
                .orElseThrow();
        var slug = source.slug();
        var target = target(service.getPractice(ctx, slug));
        StoredScripts.store(
                jdbc,
                transactions,
                workspace.getId(),
                Long.parseLong(target.expectedVersionId()),
                "export default {};");
        service.setState(ctx, slug, PracticeState.STOPPED);
        assertThatThrownBy(() -> service.setState(ctx, slug, PracticeState.ACTIVE))
                .isInstanceOf(PracticeChangeRefusedException.class);

        var preview = releases.previewReset(ctx, slug);
        var saved = releases.reset(ctx, target, tag(preview.etag()), Channel.WEB);

        assertThat(saved.getState()).isEqualTo(PracticeState.STOPPED);
        assertThat(saved.getCurrentVersion().hasScript()).isFalse();
        assertThat(saved.getCurrentVersion().getWorkflow()).isNull();
        assertThat(service.setState(ctx, slug, PracticeState.ACTIVE).getState()).isEqualTo(PracticeState.ACTIVE);
    }

    private void assertPublication(Practice saved, PracticeReleaseTargetDTO target, TestState state) {
        var current = saved.getCurrentVersion();
        var id = Objects.requireNonNull(current.getId());
        var publication = Objects.requireNonNull(
                publications.of(current.getWorkspaceId(), Set.of(id)).get(id));
        assertThat(publication.getTestState()).isEqualTo(state);
        assertThat(publication.getComparedVersionId()).isEqualTo(Long.valueOf(target.expectedVersionId()));
        assertThat(publication.getExpectation()).isEqualTo(target.expectation());
        assertThat(publication.getReason()).isEqualTo(target.reason());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @WithAdminUser
    void shouldAdvanceTheCompanionBaseOnlyWhenItTakesTheWholeOffer(boolean localText) {
        var owner = persistUser("admin");
        signIn(owner);
        var slugs = List.of("offer-names-issue", "offer-verify");
        var checks = List.of("names-issue", "verify");
        for (int i = 0; i < slugs.size(); i++) {
            customization.createPractice(
                    new CatalogPracticeInputDTO(slugs.get(i), sharedPackage(checks.get(i), "Before.")));
        }
        var workspace = createWorkspace("release-shared", "Release", "shared-org", AccountType.ORG, owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var companion = service.getPractice(ctx, slugs.getLast());
        var oldBase = Objects.requireNonNull(companion.getCatalogBase());
        var oldPin = Objects.requireNonNull(companion.getCurrentVersion().getWorkflow());
        var original = versions.definitionOf(companion.getCurrentVersion());
        var kept = localText ? DefinitionTestFixtures.rename(original, "Verify the hand-off") : original;
        if (localText) versions.append(companion, kept, null);
        for (int i = 0; i < slugs.size(); i++) {
            var slug = slugs.get(i);
            var next = sharedPackage(checks.get(i), "After.");
            customization.updatePractice(
                    slug, next, tag(customization.preview(slug, next).etag()));
        }
        assertThat(releases.list(ctx, false))
                .extracting(row -> row.practiceSlug())
                .containsAll(slugs);
        var targets = slugs.stream()
                .map(slug -> target(service.getPractice(ctx, slug)))
                .toList();
        var preview = releases.preview(
                ctx,
                slugs.getFirst(),
                new PreviewPracticeReleaseRequestDTO(Map.of(), PracticeReleaseChoice.OFFERED, targets, false));
        assertThat(preview.mixed()).isEqualTo(localText);
        var accepted = releases.accept(
                ctx,
                slugs.getFirst(),
                tag(preview.etag()),
                new AcceptPracticeReleaseRequestDTO(Map.of(), PracticeReleaseChoice.OFFERED, targets, localText),
                Channel.WEB);
        assertThat(accepted).hasSize(2);
        var opened = service.getPractice(ctx, slugs.getFirst());
        var second = service.getPractice(ctx, slugs.getLast());
        assertThat(opened.getCatalogBase())
                .isEqualTo(catalog.practice(opened.getSlug()).effective());
        var newPin = Objects.requireNonNull(opened.getCurrentVersion().getWorkflow());
        assertThat(newPin.workflowVersionId()).isNotEqualTo(oldPin.workflowVersionId());
        assertThat(second.getCurrentVersion().getWorkflow())
                .isEqualTo(new WorkflowPin(newPin.workflowVersionId(), oldPin.practiceKey()));
        assertThat(versions.definitionOf(second.getCurrentVersion())).isEqualTo(kept);
        assertThat(second.getCatalogBase())
                .isEqualTo(
                        localText ? oldBase : catalog.practice(second.getSlug()).effective());
        assertThat(releases.list(ctx, false))
                .extracting(row -> row.practiceSlug())
                .filteredOn(slugs::contains)
                .containsExactlyElementsOf(localText ? List.of(second.getSlug()) : List.of());
    }

    private static CatalogPracticeUpdateDTO sharedPackage(String check, String prompt) {
        var definition = DefinitionTestFixtures.definition(check, "Explain the change.");
        var files = DefinitionTestFixtures.workflowFiles(prompt, "scm.pull_request");
        return new CatalogPracticeUpdateDTO(
                "scm.pull_request",
                null,
                DefinitionTestFixtures.authoring(definition),
                null,
                new FolderWorkflow("hand-off", check, files),
                false);
    }

    @Test
    @WithAdminUser
    void shouldSkipAnIdenticalOfferAndAnIncompatibleKindButKeepTheOtherUpdates() {
        var owner = persistUser("admin");
        signIn(owner);
        var workspace = createWorkspace("release-list", "Release", "list-org", AccountType.ORG, owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var offers = catalog.effectiveCatalog().installablePractices();
        var same = service.getPractice(ctx, offers.getFirst().slug());
        var earlier = offers.getFirst().effective();
        same.setCatalogBase(new CatalogPracticeDocument(
                earlier.kind(),
                earlier.groupSlug(),
                DefinitionTestFixtures.rename(earlier.definition(), "An earlier name"),
                earlier.workflow()));
        var incompatible = service.getPractice(ctx, offers.get(1).slug());
        var otherKind = offers.stream()
                .filter(entry -> !entry.effective().kind().equals(incompatible.getKind()))
                .findFirst()
                .orElseThrow();
        incompatible.setCatalogSlug(otherKind.slug());
        practices.saveAllAndFlush(List.of(same, incompatible));
        var pending = offers.get(2);
        var doc = pending.effective();
        customization.updatePractice(
                pending.slug(),
                new CatalogPracticeUpdateDTO(
                        doc.kind().value(),
                        doc.groupSlug(),
                        DefinitionTestFixtures.authoring(
                                DefinitionTestFixtures.rename(doc.definition(), "An updated name")),
                        pending.position()),
                tag(pending.etag()));
        for (boolean includeDeclined : List.of(true, false)) {
            assertThat(releases.list(ctx, includeDeclined))
                    .extracting(row -> row.practiceSlug())
                    .contains(pending.slug())
                    .doesNotContain(same.getSlug(), incompatible.getSlug());
        }
    }

    private static PracticeReleaseTargetDTO target(Practice row) {
        return target(row, Expectation.NEW);
    }

    private static PracticeReleaseTargetDTO target(Practice row, Expectation expectation) {
        return new PracticeReleaseTargetDTO(
                row.getSlug(),
                Objects.requireNonNull(row.getCurrentVersion().getId()).toString(),
                expectation,
                expectation == Expectation.SAME
                        ? "The check clarifies the same question."
                        : "The check now asks another question.");
    }

    private static EntityTagPrecondition tag(String etag) {
        return EntityTagPrecondition.parse(EntityTagPrecondition.format(etag));
    }

    private void signIn(User owner) {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
    }
}
