package de.tum.cit.aet.hephaestus.practices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.core.exception.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.core.exception.PreconditionRequiredException;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogCustomizationService;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogEntryType;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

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
    PracticeService service;

    @Autowired
    PracticeReleaseService releases;

    @Autowired
    PracticeCatalogInstallationManager installer;

    @Test
    @WithAdminUser
    void shouldAppendAnAcceptedCatalogVersionAndPreserveThePinnedDefinitionAndMode() {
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
        // A customization is an edit: the catalog holds the offered definition as it saves, at the current contract.
        var offered = catalog.practice(source.slug()).effective().definition();
        assertThat(offered).isEqualTo(DefinitionTestFixtures.onCurrentContract(offeredDefinition));
        var proposal = releases.get(ctx, source.slug());
        assertThat(proposal.offeredDigest())
                .isEqualTo(digest.of(offered))
                .isNotEqualTo(digest.of(recordedDefinition))
                .isNotEqualTo(proposal.etag());
        var accepted = releases.accept(
                ctx,
                source.slug(),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(proposal.etag())),
                Map.of(
                        PracticeDefinitionField.NAME,
                        PracticeReleaseChoice.OFFERED,
                        PracticeDefinitionField.CRITERIA,
                        PracticeReleaseChoice.OFFERED,
                        PracticeDefinitionField.READS,
                        PracticeReleaseChoice.OFFERED));
        var current = service.getPractice(ctx, source.slug());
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
        assertThat(releases.list(ctx))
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
        var proposal = releases.get(ctx, source.slug());
        releases.decline(
                ctx, source.slug(), EntityTagPrecondition.parse(EntityTagPrecondition.format(proposal.etag())));
        var reloaded = service.getPractice(ctx, source.slug());
        assertThat(reloaded.getCurrentVersion().getId()).isEqualTo(first.getId());
        assertThat(reloaded.getCatalogBase())
                .isEqualTo(catalog.practice(source.slug()).effective());
        assertThat(releases.list(ctx))
                .noneMatch(release -> release.practiceSlug().equals(source.slug()));
        service.movePractice(ctx, source.slug(), null, 0);
        assertThat(service.getPractice(ctx, source.slug()).getGroup()).isNull();
        var declinedProposal = releases.get(ctx, source.slug());
        assertThatThrownBy(() -> releases.reset(ctx, source.slug(), null))
                .isInstanceOf(PreconditionRequiredException.class);
        assertThatThrownBy(() -> releases.reset(
                        ctx, source.slug(), EntityTagPrecondition.parse(EntityTagPrecondition.format(proposal.etag()))))
                .isInstanceOf(PreconditionFailedException.class);
        var reset = releases.reset(
                ctx, source.slug(), EntityTagPrecondition.parse(EntityTagPrecondition.format(declinedProposal.etag())));
        assertThat(reset.getCurrentVersion().getId()).isNotEqualTo(first.getId());
        // The catalog holds the customization as it saved, at the current contract. A reset makes the practice equal to
        // it.
        assertThat(versions.definitionOf(reset.getCurrentVersion()))
                .isEqualTo(catalog.practice(source.slug()).effective().definition())
                .isEqualTo(DefinitionTestFixtures.onCurrentContract(changed));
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
     * A catalog entry that the instance never customized is the bundled one, which still pins the predecessor contract
     * (3.0.0). A reset makes the edited practice equal to it again, with its pin: the edit moved the pin to 3.1.0.
     */
    @Test
    @WithAdminUser
    void shouldResetAnEditedCatalogPracticeToTheBundledDefinitionAtItsPredecessorPin() {
        var owner = persistUser("admin");
        var workspace =
                createWorkspace("release-reset-bundled", "Release", "reset-bundled-org", AccountType.ORG, owner);
        signIn(owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        var bundled = source.effective().definition();
        var installed = service.getPractice(ctx, source.slug());
        assertThat(versions.definitionOf(installed.getCurrentVersion())).isEqualTo(bundled);
        assertThat(bundled.reads().contract()).isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
        var edited = versions.append(installed, DefinitionTestFixtures.withCriteria(bundled, "Edited here."), null);
        assertThat(versions.definitionOf(edited).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
        var proposal = releases.get(ctx, source.slug());

        var reset = releases.reset(
                ctx, source.slug(), EntityTagPrecondition.parse(EntityTagPrecondition.format(proposal.etag())));

        assertThat(versions.definitionOf(reset.getCurrentVersion())).isEqualTo(bundled);
        assertThat(versions.definitionOf(reset.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
        assertThat(reset.getCurrentVersion().getNumber()).isEqualTo(3);
        assertThat(reset.getCurrentVersion().getIdentityKey())
                .isEqualTo(installed.getCurrentVersion().getIdentityKey());
        assertThat(reset.getCatalogBase())
                .isEqualTo(catalog.practice(source.slug()).effective());
        // The edit stays in the history at 3.1.0.
        assertThat(versions.definitionOf(edited))
                .isEqualTo(DefinitionTestFixtures.withCriteria(
                        DefinitionTestFixtures.onCurrentContract(bundled), "Edited here."));
    }

    /**
     * An instance customization is an edit, so the catalog holds it at 3.1.0. Removing the customization offers the
     * bundled definition again at 3.0.0, and accepting that release gives the practice the bundled pin back.
     */
    @Test
    @WithAdminUser
    void shouldAcceptTheBundledDefinitionAtItsPredecessorPinAfterTheCustomizationIsRemoved() {
        var owner = persistUser("admin");
        var workspace =
                createWorkspace("release-accept-bundled", "Release", "accept-bundled-org", AccountType.ORG, owner);
        signIn(owner);
        installer.install(workspace.getId());
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        var bundled = source.effective().definition();
        customization.updatePractice(
                source.slug(),
                new CatalogPracticeUpdateDTO(
                        source.effective().kind().value(),
                        source.effective().groupSlug(),
                        DefinitionTestFixtures.authoring(
                                DefinitionTestFixtures.withCriteria(bundled, "Customized for this instance.")),
                        source.position()),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(source.etag())));
        var customizedRelease = releases.get(ctx, source.slug());
        assertThat(customizedRelease.offered().reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
        var customized = releases.accept(
                ctx,
                source.slug(),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(customizedRelease.etag())),
                Map.of(
                        PracticeDefinitionField.CRITERIA,
                        PracticeReleaseChoice.OFFERED,
                        PracticeDefinitionField.READS,
                        PracticeReleaseChoice.OFFERED));
        assertThat(versions.definitionOf(customized.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
        customization.reset(
                CatalogEntryType.PRACTICE,
                source.slug(),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(
                        catalog.practice(source.slug()).etag())));
        var bundledRelease = releases.get(ctx, source.slug());
        assertThat(bundledRelease.offered()).isEqualTo(bundled);
        assertThat(releases.list(ctx))
                .anyMatch(release -> release.practiceSlug().equals(source.slug()));

        var accepted = releases.accept(
                ctx,
                source.slug(),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(bundledRelease.etag())),
                Map.of(
                        PracticeDefinitionField.CRITERIA,
                        PracticeReleaseChoice.OFFERED,
                        PracticeDefinitionField.READS,
                        PracticeReleaseChoice.OFFERED));

        assertThat(versions.definitionOf(accepted.getCurrentVersion())).isEqualTo(bundled);
        assertThat(versions.definitionOf(accepted.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
        assertThat(accepted.getCurrentVersion().getNumber()).isEqualTo(3);
        assertThat(accepted.getCatalogBase())
                .isEqualTo(catalog.practice(source.slug()).effective());
        assertThat(releases.list(ctx))
                .noneMatch(release -> release.practiceSlug().equals(source.slug()));
    }

    private void signIn(User owner) {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
    }
}
