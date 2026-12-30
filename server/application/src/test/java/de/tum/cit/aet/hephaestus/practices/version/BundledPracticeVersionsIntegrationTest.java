package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class BundledPracticeVersionsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private BundledPracticeCatalogLoader bundled;

    @Autowired
    private ClasspathSourceCatalogRegistry sources;

    @Autowired
    private PracticeReviewDigest digest;

    private long workspace;

    @BeforeEach
    void setUp() {
        var owner = persistUser("bundle-" + UUID.randomUUID().toString().substring(0, 8));
        var created = createWorkspace(
                "bundle-" + UUID.randomUUID().toString().substring(0, 8),
                "Bundle",
                "bundle-org-" + UUID.randomUUID().toString().substring(0, 8),
                AccountType.ORG,
                owner);
        workspace = Objects.requireNonNull(created.getId());
    }

    @Test
    void shouldKeepEveryBundledPracticeCapturableUnderTheCurrentContract() {
        var practices = bundled.catalog().practices();

        assertThat(practices).isNotEmpty();
        for (var entry : practices) {
            var document = entry.definition();
            var definition = document.definition();
            assertThat(UncapturableReads.of(
                            sources, definition.reads(), document.kind().value()))
                    .as(entry.slug())
                    .isNull();
            var scan = definition.scan();
            if (scan != null) {
                assertThat(UncapturableReads.of(
                                sources, scan.reads(), scan.itemKind().value()))
                        .as(entry.slug())
                        .isNull();
            }
        }
    }

    @Test
    void shouldKeepTheReviewDigestWhenACosmeticChangeIsSavedOnEachWritePath() {
        var document = scanning();
        var bundledDigest = digest.of(document.definition());
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "cosmetic",
                document.kind(),
                document.definition(),
                null,
                0,
                null,
                PracticeState.ACTIVE,
                "cosmetic"));
        var fromEditor = DefinitionTestFixtures.withLineNotes(
                document.definition(), !document.definition().lineNotes());

        var edited = versions.append(practice, fromEditor, null);
        assertThat(edited.getNumber()).isEqualTo(2);
        assertThat(digest.of(edited.getDefinition())).isEqualTo(bundledDigest);

        var reset = versions.prepareCatalog(practice, document.definition(), null, true, null);
        assertThat(digest.of(reset.getDefinition())).isEqualTo(bundledDigest);

        var criteria = versions.append(practice, withCriteria(fromEditor, "Edited here"), null);
        assertThat(digest.of(criteria.getDefinition())).isNotEqualTo(bundledDigest);
        assertThat(versions.definitionOf(criteria).reads())
                .isEqualTo(document.definition().reads());
    }

    @Test
    void shouldKeepScanReadsWhenAnEditChangesItemSources() {
        var document = scanning();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "sources", document.kind(), document.definition(), null, 0, null));
        var original = document.definition();
        var fewer =
                new PracticeReads(original.reads().sources().stream().limit(1).toList());
        assertThat(fewer).isNotEqualTo(original.reads());

        var edited = versions.definitionOf(versions.append(practice, withReads(original, fewer), null));

        assertThat(edited.reads()).isEqualTo(fewer);
        assertThat(edited.scan()).isEqualTo(original.scan());
    }

    @Test
    void shouldResetACustomizedPracticeToTheCatalog() {
        var document = first();
        var customized = withCriteria(document.definition(), "Customized here");
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "customized-reset",
                document.kind(),
                customized,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                "customized-reset"));
        versions.append(practice, withCriteria(customized, "Edited here"), null);

        var reset = versions.prepareCatalog(practice, customized, null, true, null);

        assertThat(versions.definitionOf(reset)).isEqualTo(customized);
    }

    @Test
    void shouldSaveTheDefinitionFromAFolderAsADraft() {
        var document = first();
        var folder = withCriteria(document.definition(), "Saved as a draft from a folder");

        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace, "draft-from-folder", document.kind(), folder, null, 0, null, PracticeState.DRAFT, null));

        assertThat(versions.definitionOf(draft.getCurrentVersion())).isEqualTo(folder);
    }

    @Test
    void shouldUseTheCurrentVersionForAnUnchangedTrial() {
        var document = first();
        var customized = withCriteria(document.definition(), "Customized here");
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "trial", document.kind(), customized, null, 0, null, PracticeState.ACTIVE, "trial"));

        var proposed = versions.propose(practice, customized, null);

        assertThat(proposed.getId()).isEqualTo(practice.getCurrentVersion().getId());
    }

    private CatalogPracticeDocument first() {
        return bundled.catalog().practices().stream()
                .map(BundledPracticeCatalog.BundledEntry::definition)
                .filter(document -> document.definition().scan() == null)
                .findFirst()
                .orElseThrow();
    }

    private CatalogPracticeDocument scanning() {
        return bundled.catalog().practices().stream()
                .map(BundledPracticeCatalog.BundledEntry::definition)
                .filter(document -> document.definition().scan() != null)
                .findFirst()
                .orElseThrow();
    }

    private static PracticeDefinition withReads(PracticeDefinition definition, PracticeReads reads) {
        return new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                reads,
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                definition.scan(),
                definition.lineNotes(),
                definition.guidance());
    }

    private static PracticeDefinition withCriteria(PracticeDefinition definition, String criteria) {
        return new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                definition.reads(),
                definition.reviewedBy(),
                criteria,
                definition.script(),
                definition.scan(),
                definition.lineNotes(),
                definition.guidance());
    }
}
