package de.tum.cit.aet.hephaestus.learning.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PracticeKinds;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class PracticeDefinitionValidatorTest extends BaseUnitTest {
    private static final ItemKind NOTE = new ItemKind("notebook.note");
    private static final SourceKind NOTE_TEXT = new SourceKind("notebook.text");
    private PracticeDefinitionValidator validator;
    private WorkDeclarations sources;
    private ItemDescriptorRegistry catalog;
    private ItemDescriptor descriptor;

    @BeforeEach
    void setUp() {
        sources = mock(WorkDeclarations.class);
        catalog = mock(ItemDescriptorRegistry.class);
        descriptor = mock(ItemDescriptor.class);
        lenient()
                .when(catalog.sourcesFor("github.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        lenient().when(catalog.reviewable("pull_request")).thenReturn(List.of(descriptor));
        lenient().when(catalog.common(new ItemKind("github.pull_request"))).thenReturn("pull_request");
        lenient().when(descriptor.kind()).thenReturn(new ItemKind("github.pull_request"));
        lenient().when(descriptor.reviewable()).thenReturn(true);
        var manifests = mock(IntegrationManifestRegistry.class);
        lenient()
                .when(manifests.kind(new ItemKind("github.pull_request")))
                .thenReturn(Optional.of(new Kind(
                        "pull_request",
                        new Words("pull request", "pull requests"),
                        new Help("Read the text.", "Find by title."),
                        Map.of(),
                        Map.of(),
                        Map.of(EventType.OPENED, EventUse.once("Opened")),
                        Set.of(AboutRole.AUTHOR.person()),
                        List.of())));
        lenient()
                .when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of()));
        validator = new PracticeDefinitionValidator(sources, catalog, manifests);
    }

    @Test
    void distinguishesSubmittedBoardsFromConnectedDesignEventsAndReads() {
        var items = new ItemDescriptorRegistry(
                List.of(new CapturedBoardDescriptor(), new FigmaFileDescriptor()), ToolManifests.all());
        var designs = new PracticeDefinitionValidator(sources, items, ToolManifests.all());
        var kind = new PracticeKind("design");
        var submitted = design("design.work.elements", false);
        var connected = design("design.file.node", true);
        designs.validate(10L, kind, submitted);
        designs.validate(kind, connected);
        assertThatThrownBy(() -> designs.validate(10L, kind, connected)).isInstanceOf(InvalidInputException.class);
        var file = mock(WorkDeclarations.Declaration.class);
        when(file.kind()).thenReturn(FigmaFileDescriptor.FILE);
        when(file.sources()).thenReturn(Set.of(new SourceKind("design.file.node"), new SourceKind("design.content")));
        when(file.destinations()).thenReturn(Set.of(CopyCapability.PRACTICE_PAGE));
        when(sources.connected(10L)).thenReturn(List.of(file));
        designs.validate(10L, kind, connected);
        designs.validate(10L, kind, submitted);
        designs.validate(10L, kind, design("design.content", true));
        assertThatThrownBy(() -> designs.validate(10L, kind, design("design.work.elements", true)))
                .isInstanceOf(InvalidInputException.class);
    }

    private static PracticeDefinition design(String part, boolean connected) {
        var original = DefinitionTestFixtures.definition();
        return new PracticeDefinition(
                original.name(),
                new ReviewOn(connected ? List.of("new_version") : List.of(), Map.of()),
                null,
                connected ? AboutRole.AUTHOR : null,
                new PracticeReads(List.of(new PracticeReadSource(new SourceKind(part), ReadNeed.REQUIRED))),
                original.reviewedBy(),
                original.criteria(),
                null,
                true,
                original.guidance());
    }

    @Test
    void acceptsACommentOrThePrivatePageWhenThePracticePrefersAPlace() {
        var definition = DefinitionTestFixtures.definition();
        var kind = new PracticeKind("pull_request");
        var nativeKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        var selected = mock(WorkDeclarations.Declaration.class);
        when(sources.connected(10L)).thenReturn(List.of(selected));
        when(selected.kind()).thenReturn(nativeKind);
        when(selected.sources()).thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        when(catalog.require(nativeKind)).thenReturn(descriptor);
        assertThatThrownBy(() -> validator.validate(10L, kind, definition))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("private practice page");
        when(selected.destinations()).thenReturn(Set.of(CopyCapability.PRACTICE_PAGE));
        validator.validate(10L, kind, definition);
        when(selected.destinations()).thenReturn(Set.of());
        when(sources.commentsOn(nativeKind)).thenReturn(true);
        validator.validate(10L, kind, definition);
    }

    @Test
    void shouldAcceptExplicitNobodyWithoutChoosingAnAuthor() {
        var original = DefinitionTestFixtures.definition();
        var nobody = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                null,
                null,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                null,
                true,
                original.guidance());
        validator.validate(new PracticeKind("pull_request"), nobody);
        assertThat(nobody.about()).isNull();
    }

    @Test
    void shouldRefuseAnUnsupportedRoleBeforeAReviewCanRun() {
        var original = DefinitionTestFixtures.definition();
        var unsupported = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                null,
                AboutRole.MERGER,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                null,
                true,
                original.guidance());
        assertThatThrownBy(() -> validator.validate(new PracticeKind("pull_request"), unsupported))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseEventsAndRolesThatTheExactItemDescriptorDoesNotOffer() {
        var manifests = ScmLabelFixtures.manifests();
        var registered = new PracticeDefinitionValidator(
                sources,
                new ItemDescriptorRegistry(
                        List.of(
                                new PullRequestItemDescriptor(),
                                new GitLabMergeRequestDescriptor(),
                                new IssueItemDescriptor()),
                        ToolManifests.all()),
                manifests);
        var change = new PracticeKind("pull_request");
        // GitLab sends no such event, and there it starts nothing.
        var submitted = DefinitionTestFixtures.withReviewOn(
                DefinitionTestFixtures.definition(), new ReviewOn(List.of("review_submitted"), Map.of()));
        registered.validate(change, submitted);
        registered.validate(change, DefinitionTestFixtures.withAbout(submitted, AboutRole.REVIEWER));
        // No tool sends the first event. Authoring cannot bind the second one.
        for (String event : List.of("submitted", "hephaestus.carried"))
            assertThatThrownBy(() -> registered.validate(
                            change,
                            DefinitionTestFixtures.withReviewOn(
                                    DefinitionTestFixtures.definition(), new ReviewOn(List.of(event), Map.of()))))
                    .hasMessage("Choose review events offered for this item kind.");
        var issue = new ItemKind(ItemKind.GITHUB_ISSUE);
        assertThatThrownBy(() -> registered.validate(
                        PracticeKinds.of(issue),
                        DefinitionTestFixtures.withAbout(
                                DefinitionTestFixtures.definition(issue, "Read the issue", "Describe the issue.", null),
                                AboutRole.REVIEWER)))
                .hasMessage("Choose an About role offered for this item kind.");
        assertThat(UnofferedItemCapabilities.of(
                        manifests
                                .kind(new ItemKind(ItemKind.GITLAB_MERGE_REQUEST))
                                .orElseThrow(),
                        submitted))
                .isEqualTo(new UnofferedItemCapabilities(List.of("review_submitted"), null));
        assertThat(UnofferedItemCapabilities.of(
                        manifests
                                .kind(new ItemKind(ItemKind.GITHUB_PULL_REQUEST))
                                .orElseThrow(),
                        DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), null)))
                .isNull();
    }

    @Test
    void shouldRefuseWhitespaceOnlyCriteria() {
        var invalid = DefinitionTestFixtures.definition("Valid name", " \n");
        assertThatThrownBy(() -> validator.validate(new PracticeKind("pull_request"), invalid))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepTheReadsWhenPeopleReviewThePractice() {
        var original = DefinitionTestFixtures.definition();
        var people = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                null,
                original.about(),
                original.reads(),
                new ReviewedBy(
                        ReviewedByKind.PEOPLE,
                        new ReviewLimit("HUMAN_JUDGMENT", "People need to judge this work."),
                        List.of()),
                original.criteria(),
                null,
                false,
                original.guidance());
        // Every reviewer keeps the reads, so choosing Hephaestus again restores them.
        assertThatNoException().isThrownBy(() -> validator.validate(new PracticeKind("pull_request"), people));
    }

    @Test
    void shouldAllowARepositorySource() {
        var checkout = new SourceKind("scm.repository.tree");
        when(catalog.sourcesFor("github.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core"), checkout));
        when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of()));
        var readsCheckout = withReads(
                DefinitionTestFixtures.definition(),
                new PracticeReads(List.of(
                        new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED),
                        new PracticeReadSource(checkout, ReadNeed.OPTIONAL))));

        assertThatNoException().isThrownBy(() -> validator.validate(new PracticeKind("pull_request"), readsCheckout));
    }

    @Test
    void shouldRefuseAScriptOnEveryDefinition() {
        var kind = new PracticeKind("pull_request");
        var scripted = DefinitionTestFixtures.withScript(DefinitionTestFixtures.definition(), "export default {};");
        assertThatThrownBy(() -> validator.validate(kind, scripted))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Practice scripts are now workflows. Save a workflow.ts with this practice."
                        + " The guide \"Practice files\" has two examples.");
    }

    private static PracticeDefinition withReads(PracticeDefinition original, PracticeReads reads) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                reads,
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.commentAtPlace(),
                original.guidance());
    }

    /**
     * A tool with a kind of item, a common name and a part type that no shared code names. {@code WorkflowVocabularyTest}
     * gives its names to a Workflow. {@code ItemEvidenceTest} reads the same notes in a session and stores them.
     */
    @Test
    void shouldOfferAndAcceptAPracticeForTheKindOfAConnectedTool() {
        var manifests = new IntegrationManifestRegistry(List.of(new Notebook()));
        var items = new ItemDescriptorRegistry(List.of(new Note()), manifests);
        ObjectProvider<Integration<?, ?, ?, ?>> integrations = mock();
        when(integrations.stream()).thenAnswer(_ -> Stream.of(new NotebookProvider(Map.of()).integration()));
        ItemReaders connections = mock();
        when(connections.active(5)).thenReturn(Map.of(2L, "notebook"));
        when(connections.active(6)).thenReturn(Map.of());
        var work = new WorkDeclarations(integrations, manifests, items, connections, mock(WorkItems.class));
        var kind = new PracticeKind("note");
        var offered = new PracticeDefinitionOptionsService(items, manifests, work).options(5L);
        assertThat(offered.itemTypes()).singleElement().satisfies(type -> {
            assertThat(type.kind()).isEqualTo("note");
            assertThat(type.events()).extracting(event -> event.name()).containsExactly("opened");
            assertThat(type.aboutRoles()).containsExactly(AboutRole.AUTHOR);
            assertThat(type.readSources()).extracting(source -> source.source()).containsExactly("notebook.text");
        });

        var validator = new PracticeDefinitionValidator(work, items, manifests);
        validator.validate(5L, kind, practice("opened"));
        assertThatThrownBy(() -> validator.validate(5L, kind, practice("published")))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> validator.validate(6L, kind, practice("opened")))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("connected");
    }

    private static PracticeDefinition practice(String event) {
        var original = DefinitionTestFixtures.definition();
        return new PracticeDefinition(
                original.name(),
                new ReviewOn(List.of(event), Map.of()),
                null,
                AboutRole.AUTHOR,
                new PracticeReads(List.of(new PracticeReadSource(NOTE_TEXT, ReadNeed.REQUIRED))),
                original.reviewedBy(),
                original.criteria(),
                null,
                false,
                original.guidance());
    }

    private static final class Notebook implements IntegrationManifest {
        @Override
        public IntegrationKind kind() {
            return new IntegrationKind("NOTEBOOK", IntegrationFamily.DOCUMENTATION, "Notebook");
        }

        @Override
        public Map<String, Kind> kinds() {
            return new NotebookProvider(Map.of()).kinds();
        }

        @Override
        public ReviewContribution reviewContribution() {
            return new ReviewContribution(Set.of(NOTE), Map.of());
        }
    }

    private static final class Note implements ItemDescriptor {
        @Override
        public ItemKind kind() {
            return NOTE;
        }

        @Override
        public Set<CopyCapability> copyCapabilities() {
            return Set.of(CopyCapability.PRACTICE_PAGE);
        }

        @Override
        public boolean reviewable() {
            return true;
        }

        @Override
        public ItemEvidence evidence() {
            return ItemEvidence.record("notebook/note.schema.json", NOTE_TEXT);
        }

        @Override
        public ReviewCapabilities reviewCapabilities() {
            return new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of());
        }

        @Override
        public List<ReviewPart> reviewParts() {
            return List.of(new ReviewPart(NOTE_TEXT, PartType.TEXT.wire(), "Text", false));
        }
    }
}
