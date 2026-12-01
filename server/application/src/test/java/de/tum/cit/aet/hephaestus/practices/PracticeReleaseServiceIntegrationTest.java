package de.tum.cit.aet.hephaestus.practices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.core.exception.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.core.exception.PreconditionRequiredException;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogCustomizationService;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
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
        var practice = service.setFeedbackMode(ctx, source.slug(), FeedbackMode.OFF);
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
        service.setFeedbackMode(ctx, source.slug(), FeedbackMode.OFF);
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
}
