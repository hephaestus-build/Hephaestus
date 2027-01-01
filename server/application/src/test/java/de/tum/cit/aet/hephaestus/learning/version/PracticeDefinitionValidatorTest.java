package de.tum.cit.aet.hephaestus.learning.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PracticeDefinitionValidatorTest extends BaseUnitTest {
    private PracticeDefinitionValidator validator;
    private WorkDeclarations sources;
    private ItemDescriptorRegistry catalog;
    private ItemDescriptor descriptor;

    @BeforeEach
    void setUp() {
        sources = mock(WorkDeclarations.class);
        catalog = mock(ItemDescriptorRegistry.class);
        var options = catalog;
        descriptor = mock(ItemDescriptor.class);
        var event = mock(ItemEventDefinition.class);
        lenient()
                .when(catalog.sourcesFor("github.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        lenient().when(options.all()).thenReturn(List.of(descriptor));
        var core = new SourceKind("scm.pull-request.core");
        lenient().when(catalog.requireSource(core)).thenReturn(new ReviewPart(core, "description", "Details", false));
        lenient().when(descriptor.kind()).thenReturn(new ItemKind("github.pull_request"));
        lenient().when(descriptor.reviewable()).thenReturn(true);
        lenient().when(descriptor.roles()).thenReturn(Set.of(AboutRole.AUTHOR));
        lenient().when(descriptor.events()).thenReturn(List.of(event));
        lenient().when(event.name()).thenReturn(new ItemEventName("github.pull_request.opened"));
        lenient().when(event.bindableForAuthoring()).thenReturn(true);
        lenient()
                .when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of()));
        validator = new PracticeDefinitionValidator(sources, options);
    }

    @Test
    void distinguishesSubmittedBoardsFromConnectedDesignEventsAndReads() {
        var items = new ItemDescriptorRegistry(List.of(new CapturedBoardDescriptor(), new FigmaFileDescriptor()));
        var designs = new PracticeDefinitionValidator(sources, items);
        var kind = new PracticeKind("design");
        var submitted = design("design.work.elements", false);
        var connected = design("design.file.pages", true);
        designs.validate(10L, kind, submitted);
        designs.validate(kind, connected);
        assertThatThrownBy(() -> designs.validate(10L, kind, connected)).isInstanceOf(InvalidInputException.class);
        var file = mock(WorkDeclarations.Declaration.class);
        when(file.kind()).thenReturn(FigmaFileDescriptor.FILE);
        when(file.sources()).thenReturn(Set.of(new SourceKind("design.file.pages"), new SourceKind("design.content")));
        when(file.destinations()).thenReturn(Set.of(CopyCapability.PRACTICE_PAGE));
        when(sources.connected(10L)).thenReturn(List.of(file));
        designs.validate(10L, kind, connected);
        designs.validate(10L, kind, submitted);
        designs.validate(10L, kind, design("design.content", true));
        assertThatThrownBy(() -> designs.validate(10L, kind, design("design.work.elements", true)))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void acceptsOneFrameOnlyAsOptionalEvidenceAlongsideTheFile() {
        var items = new ItemDescriptorRegistry(List.of(new FigmaFileDescriptor()));
        var designs = new PracticeDefinitionValidator(sources, items);
        var kind = new PracticeKind("design");
        var file = mock(WorkDeclarations.Declaration.class);
        when(file.kind()).thenReturn(FigmaFileDescriptor.FILE);
        when(file.sources()).thenReturn(items.sourcesFor("figma.file"));
        when(file.destinations()).thenReturn(Set.of(CopyCapability.PRACTICE_PAGE));
        when(sources.connected(10L)).thenReturn(List.of(file));
        var original = design("design.file.pages", true);
        for (var part : List.of("design.file.frame", "design.file.image")) {
            for (var need : ReadNeed.values()) {
                var definition = withReads(
                        original,
                        new PracticeReads(List.of(
                                original.reads().sources().getFirst(),
                                new PracticeReadSource(new SourceKind(part), need))));
                if (need == ReadNeed.OPTIONAL) {
                    designs.validate(kind, definition);
                    designs.validate(10L, kind, definition);
                } else {
                    assertThatThrownBy(() -> designs.validate(kind, definition))
                            .isInstanceOf(InvalidInputException.class);
                    assertThatThrownBy(() -> designs.validate(10L, kind, definition))
                            .isInstanceOf(InvalidInputException.class);
                }
            }
        }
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
        var kind = new PracticeKind("change");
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
        validator.validate(new PracticeKind("change"), nobody);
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
        assertThatThrownBy(() -> validator.validate(new PracticeKind("change"), unsupported))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseEventsAndRolesThatTheExactItemDescriptorDoesNotOffer() {
        var registered = new PracticeDefinitionValidator(
                sources,
                new ItemDescriptorRegistry(
                        List.of(new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor())));
        lenient()
                .when(catalog.sourcesFor("github.pull_request_review"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        var pullRequest = new PracticeKind("change");
        var review = new PracticeKind("review");
        var submitted = new ReviewOn(List.of("submitted"), Map.of());
        var author = DefinitionTestFixtures.withReviewOn(DefinitionTestFixtures.definition(), submitted);

        // The pull request descriptor does not merge its member kinds' events.
        assertThatThrownBy(() -> registered.validate(pullRequest, author))
                .hasMessage("Choose review events offered for this item kind.");
        // An offered event that authoring cannot bind stays refused for a new definition.
        assertThatThrownBy(() -> registered.validate(
                        pullRequest,
                        DefinitionTestFixtures.withReviewOn(
                                DefinitionTestFixtures.definition(),
                                new ReviewOn(List.of("linked_issue_updated"), Map.of()))))
                .hasMessage("Choose review events offered for this item kind.");
        assertThatThrownBy(() -> registered.validate(review, author))
                .hasMessage("Choose an About role offered for this item kind.");
        registered.validate(review, DefinitionTestFixtures.withAbout(author, AboutRole.REVIEWER));
        assertThat(UnofferedItemCapabilities.of(new PullRequestItemDescriptor(), author))
                .isEqualTo(new UnofferedItemCapabilities(List.of("submitted"), null));
        assertThat(UnofferedItemCapabilities.of(
                        new PullRequestItemDescriptor(),
                        DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), null)))
                .isNull();
    }

    @Test
    void shouldRefuseWhitespaceOnlyCriteria() {
        var invalid = DefinitionTestFixtures.definition("Valid name", " \n");
        assertThatThrownBy(() -> validator.validate(new PracticeKind("change"), invalid))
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
        assertThatNoException().isThrownBy(() -> validator.validate(new PracticeKind("change"), people));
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

        assertThatNoException().isThrownBy(() -> validator.validate(new PracticeKind("change"), readsCheckout));
    }

    @Test
    void shouldRefuseAScriptOnEveryDefinition() {
        var kind = new PracticeKind("change");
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
}
