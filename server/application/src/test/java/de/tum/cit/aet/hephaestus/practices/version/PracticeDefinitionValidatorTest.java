package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalog;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PracticeDefinitionValidatorTest extends BaseUnitTest {
    private PracticeDefinitionValidator validator;
    private ClasspathSourceCatalogRegistry sources;
    private SourceCatalog catalog;
    private ItemDescriptor descriptor;

    @BeforeEach
    void setUp() {
        sources = mock(ClasspathSourceCatalogRegistry.class);
        catalog = mock(SourceCatalog.class);
        var options = mock(ItemDescriptorRegistry.class);
        descriptor = mock(ItemDescriptor.class);
        var event = mock(ItemEventDefinition.class);
        lenient().when(sources.current()).thenReturn(catalog);
        lenient()
                .when(catalog.sourcesFor("scm.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        lenient().when(options.require(new ItemKind("scm.pull_request"))).thenReturn(descriptor);
        lenient().when(descriptor.reviewable()).thenReturn(true);
        lenient().when(descriptor.roles()).thenReturn(Set.of(AboutRole.AUTHOR));
        lenient().when(descriptor.events()).thenReturn(List.of(event));
        lenient().when(event.name()).thenReturn(new ItemEventName("scm.pull_request.opened"));
        lenient().when(event.bindableForAuthoring()).thenReturn(true);
        lenient()
                .when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of()));
        validator = new PracticeDefinitionValidator(sources, options);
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
        validator.validate(new ItemKind("scm.pull_request"), nobody);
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
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), unsupported))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseEventsAndRolesThatTheExactItemDescriptorDoesNotOffer() {
        var registered = new PracticeDefinitionValidator(
                sources,
                new ItemDescriptorRegistry(
                        List.of(new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor())));
        lenient()
                .when(catalog.sourcesFor("scm.pull_request_review"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        var pullRequest = new ItemKind("scm.pull_request");
        var review = new ItemKind("scm.pull_request_review");
        var submitted = new ReviewOn(List.of(new ItemEventName("scm.pull_request_review.submitted")), Map.of());
        var author = DefinitionTestFixtures.withReviewOn(DefinitionTestFixtures.definition(), submitted);

        // The pull request descriptor does not merge its member kinds' events.
        assertThatThrownBy(() -> registered.validate(pullRequest, author))
                .hasMessage("Choose review events offered for this item kind.");
        // An offered event that authoring cannot bind stays refused for a new definition.
        assertThatThrownBy(() -> registered.validate(
                        pullRequest,
                        DefinitionTestFixtures.withReviewOn(
                                DefinitionTestFixtures.definition(),
                                new ReviewOn(
                                        List.of(new ItemEventName("scm.pull_request.linked_issue_updated")),
                                        Map.of()))))
                .hasMessage("Choose review events offered for this item kind.");
        assertThatThrownBy(() -> registered.validate(review, author))
                .hasMessage("Choose an About role offered for this item kind.");
        registered.validate(review, DefinitionTestFixtures.withAbout(author, AboutRole.REVIEWER));
        assertThat(UnofferedItemCapabilities.of(new PullRequestItemDescriptor(), author))
                .isEqualTo(new UnofferedItemCapabilities(
                        List.of(new ItemEventName("scm.pull_request_review.submitted")), null));
        assertThat(UnofferedItemCapabilities.of(
                        new PullRequestItemDescriptor(),
                        DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), null)))
                .isNull();
    }

    @Test
    void shouldRefuseWhitespaceOnlyCriteria() {
        var invalid = DefinitionTestFixtures.definition("Valid name", " \n");
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), invalid))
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
        assertThatNoException().isThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), people));
    }

    @Test
    void shouldAllowARepositorySource() {
        var checkout = new SourceKind("scm.repository.tree");
        when(catalog.sourcesFor("scm.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core"), checkout));
        when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of()));
        var readsCheckout = withReads(
                DefinitionTestFixtures.definition(),
                new PracticeReads(List.of(
                        new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED),
                        new PracticeReadSource(checkout, ReadNeed.OPTIONAL))));

        assertThatNoException().isThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), readsCheckout));
    }

    @Test
    void shouldRefuseAScriptOnEveryDefinition() {
        var kind = new ItemKind("scm.pull_request");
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
                original.lineNotes(),
                original.guidance());
    }
}
