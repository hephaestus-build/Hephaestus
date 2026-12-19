package de.tum.cit.aet.hephaestus.practices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.catalog.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.model.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The source contract 3.1.0 accepts the bundled catalog's 3.0.0 pins while their sources are unchanged: nothing an
 * instance already runs is withheld, an unchanged adoption keeps its pin, an edit moves it, and a newly authored
 * definition must pin 3.1.0.
 */
class SourceContractPinsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private BundledPracticeCatalogLoader bundled;

    @Autowired
    private ClasspathSourceCatalogRegistry sources;

    @Autowired
    private PracticeService practiceService;

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    private long workspace;
    private WorkspaceContext context;

    @BeforeEach
    void setUp() {
        var owner = persistUser("pins-" + UUID.randomUUID().toString().substring(0, 8));
        var created = createWorkspace(
                "pins-" + UUID.randomUUID().toString().substring(0, 8),
                "Pins",
                "pins-org-" + UUID.randomUUID().toString().substring(0, 8),
                AccountType.ORG,
                owner);
        workspace = Objects.requireNonNull(created.getId());
        context = WorkspaceContext.fromWorkspace(created, Set.of(), null);
    }

    @Test
    void shouldKeepEveryBundledPracticeCapturableUnderTheCurrentContract() {
        var practices = bundled.catalog().practices();

        assertThat(practices).isNotEmpty();
        for (var entry : practices) {
            var document = entry.definition();
            var definition = document.definition();
            assertThat(definition.reads().contract())
                    .as(entry.slug())
                    .isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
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
    void shouldKeepThePredecessorPinOfAnUnchangedAdoption() {
        var document = first();

        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "unchanged", document.kind(), document.definition(), null, 0, null));

        assertThat(versions.definitionOf(practice.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
    }

    @Test
    void shouldRefuseANewAuthoredDefinitionPinnedToThePredecessor() {
        var document = first();
        var authored = withCriteria(document.definition(), "Authored here");

        assertThatThrownBy(() -> versions.create(new PracticeVersionService.NewPractice(
                        workspace, "authored", document.kind(), authored, null, 0, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldMoveThePinToTheCurrentContractWhenAPredecessorPracticeIsEdited() {
        var document = first();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "edited", document.kind(), document.definition(), null, 0, null));

        var edited = versions.append(practice, withCriteria(document.definition(), "Edited here"), null);

        var saved = versions.definitionOf(edited);
        assertThat(saved.reads().contract()).isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
        assertThat(saved.criteria()).isEqualTo("Edited here");
        assertThat(saved.reads().sources())
                .isEqualTo(document.definition().reads().sources());
    }

    @Test
    void shouldKeepThePredecessorPinOfACatalogPracticeThatAnInstanceCustomized() {
        var document = first();
        var customized = withCriteria(document.definition(), "Customized before the current contract");

        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "customized",
                document.kind(),
                customized,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                null,
                "customized"));

        assertThat(versions.definitionOf(practice.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
    }

    @Test
    void shouldSaveAnEditOfACustomizedCatalogPracticeAtTheCurrentContract() {
        var document = first();
        var customized = withCriteria(document.definition(), "Customized before the current contract");
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "customized-edit",
                document.kind(),
                customized,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                null,
                "customized-edit"));

        var edited = versions.append(practice, withCriteria(customized, "Edited after the current contract"), null);

        assertThat(versions.definitionOf(edited).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
    }

    @Test
    void shouldKeepThePredecessorPinWhenACustomizedCatalogPracticeIsResetToTheCatalog() {
        var document = first();
        var customized = withCriteria(document.definition(), "Customized before the current contract");
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "customized-reset",
                document.kind(),
                customized,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                null,
                "customized-reset"));
        versions.append(practice, withCriteria(customized, "Edited here"), null);

        var reset = versions.appendFromCatalog(practice, customized, null);

        assertThat(versions.definitionOf(reset)).isEqualTo(customized);
    }

    @Test
    void shouldSaveADraftThatAFolderMadeAtTheCurrentContract() {
        var document = first();
        var folder = withCriteria(document.definition(), "Saved as a draft from a folder");

        var draft = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "draft-from-folder",
                document.kind(),
                folder,
                null,
                0,
                null,
                PracticeState.DRAFT,
                null,
                null));

        assertThat(versions.definitionOf(draft.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
    }

    @Test
    void shouldTakeAFolderOnThePredecessorContractAsTheCurrentVersionOfAPracticeSavedFromIt() {
        var document = first();
        var folder = withCriteria(document.definition(), "Written in the practice repository");
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "folder-current",
                document.kind(),
                folder,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                "0123456789abcdef0123456789abcdef01234567",
                null));

        assertThat(versions.isCurrent(practice, folder)).isTrue();
        assertThat(versions.isCurrent(practice, withCriteria(folder, "Changed in the practice repository")))
                .isFalse();
    }

    @Test
    void shouldSaveAFolderOfThePracticeRepositoryAtTheCurrentContract() {
        var document = first();
        var folder = withCriteria(document.definition(), "Written in the practice repository");

        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "from-folder",
                document.kind(),
                folder,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                "0123456789abcdef0123456789abcdef01234567",
                null));

        assertThat(versions.definitionOf(practice.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
    }

    @Test
    void shouldTakeAnUnchangedTrialOfAPredecessorPracticeAsItsCurrentVersion() {
        var document = first();
        var customized = withCriteria(document.definition(), "Customized before the current contract");
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "trial", document.kind(), customized, null, 0, null, PracticeState.ACTIVE, null, "trial"));

        var tried = versions.tryOut(practice, customized, null);

        assertThat(tried.getId()).isEqualTo(practice.getCurrentVersion().getId());
    }

    @Test
    void shouldKeepThePredecessorPinWhenAnUnchangedPracticeMovesToTheRepository() {
        var document = first();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "move-unchanged", document.kind(), document.definition(), null, 0, null));
        var before = practice.getCurrentVersion();

        var moved = practiceService.moveToRepository(
                context,
                "move-unchanged",
                new CatalogPracticeDocument(document.kind(), null, document.definition()),
                COMMIT);

        assertThat(moved.getEditedIn()).isEqualTo(PracticeEditedIn.REPOSITORY);
        assertThat(moved.getCurrentVersion().getId()).isEqualTo(before.getId());
        assertThat(versions.definitionOf(moved.getCurrentVersion()).reads().contract())
                .isEqualTo(ClasspathSourceCatalogRegistry.PREDECESSOR_VERSION_VALUE);
    }

    @Test
    void shouldSaveAChangedFolderAtTheCurrentContractWhenAPracticeMovesToTheRepository() {
        var document = first();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace, "move-changed", document.kind(), document.definition(), null, 0, null));
        var before = practice.getCurrentVersion();
        var folder = withCriteria(document.definition(), "Written in the practice repository");

        var moved = practiceService.moveToRepository(
                context, "move-changed", new CatalogPracticeDocument(document.kind(), null, folder), COMMIT);

        assertThat(moved.getEditedIn()).isEqualTo(PracticeEditedIn.REPOSITORY);
        assertThat(moved.getCurrentVersion().getId()).isNotEqualTo(before.getId());
        assertThat(moved.getCurrentVersion().getNumber()).isEqualTo(2);
        assertThat(moved.getCurrentVersion().getSourceCommit()).isEqualTo(COMMIT);
        var saved = versions.definitionOf(moved.getCurrentVersion());
        assertThat(saved.reads().contract()).isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE);
        assertThat(saved.criteria()).isEqualTo("Written in the practice repository");
        assertThat(versions.definitionOf(before)).isEqualTo(document.definition());
    }

    private CatalogPracticeDocument first() {
        return bundled.catalog().practices().stream()
                .map(BundledPracticeCatalog.BundledEntry::definition)
                .filter(document -> document.definition().scan() == null)
                .findFirst()
                .orElseThrow();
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
                definition.guidance(),
                null);
    }
}
