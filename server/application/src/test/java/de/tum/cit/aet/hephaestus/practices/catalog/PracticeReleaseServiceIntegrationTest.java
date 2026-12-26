package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionRequiredException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseFieldDTO;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeService;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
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
        var offered = catalog.practice(source.slug()).effective().definition();
        assertThat(offered).isEqualTo(offeredDefinition);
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
        var unchanged = releases.get(ctx, source.slug());
        assertThat(unchanged.fields()).isEmpty();
        assertThat(unchanged.offered()).isEqualTo(onCurrent);

        var reset = releases.reset(
                ctx, source.slug(), EntityTagPrecondition.parse(EntityTagPrecondition.format(unchanged.etag())));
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
        var offer = releases.get(ctx, source.slug());
        assertThat(offer.fields())
                .extracting(PracticeReleaseFieldDTO::field)
                .containsExactly(PracticeDefinitionField.LINE_NOTES);
        var accepted = releases.accept(
                ctx,
                source.slug(),
                EntityTagPrecondition.parse(EntityTagPrecondition.format(offer.etag())),
                Map.of(PracticeDefinitionField.LINE_NOTES, PracticeReleaseChoice.OFFERED));

        assertThat(versions.definitionOf(accepted.getCurrentVersion()))
                .isEqualTo(DefinitionTestFixtures.onCurrentContract(renamed));
        assertThat(digest.of(accepted.getCurrentVersion().getDefinition())).isEqualTo(digest.of(onCurrent));
        assertThat(releases.list(ctx))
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
                digest.of(definition)));
        practice.setCurrentVersion(moved);
        practices.saveAndFlush(practice);
    }

    private void signIn(User owner) {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(accountId(owner)), new String[] {"app_admin"}, "mock-jwt-token-for-admin-user"));
    }
}
