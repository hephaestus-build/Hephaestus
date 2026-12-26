package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.spi.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.CompletenessPolicy;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalog;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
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
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeDefinitionValidatorTest extends BaseUnitTest {
    private PracticeDefinitionValidator validator;
    private ClasspathSourceCatalogRegistry sources;
    private SourceCatalog catalog;
    private ItemDescriptor descriptor;

    @BeforeEach
    void setUp() {
        sources = mock(ClasspathSourceCatalogRegistry.class);
        catalog = mock(SourceCatalog.class);
        var options = mock(PracticeItemOptions.class);
        descriptor = mock(ItemDescriptor.class);
        var event = mock(ItemEventDefinition.class);
        lenient().when(sources.current()).thenReturn(catalog);
        lenient().when(catalog.version()).thenReturn(new SourceContractVersion("3.2.0"));
        lenient()
                .when(catalog.sourcesFor("scm.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core")));
        lenient().when(options.require(new ItemKind("scm.pull_request"))).thenReturn(descriptor);
        lenient().when(descriptor.roles()).thenReturn(Set.of(AboutRole.AUTHOR));
        lenient().when(descriptor.events()).thenReturn(List.of(event));
        lenient().when(event.name()).thenReturn(new ItemEventName("scm.pull_request.opened"));
        lenient().when(event.bindableForAuthoring()).thenReturn(true);
        lenient()
                .when(descriptor.reviewCapabilities())
                .thenReturn(
                        new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of(), Set.of(), Set.of(), false));
        validator = new PracticeDefinitionValidator(JsonMapper.builder().build(), sources, options);
    }

    /** An admin who brings back a retired seed practice saves it as Hephaestus again, against the real catalog. */
    @Test
    void shouldAcceptARetiredSeedPracticeAsNobodyAndAgainAsHephaestus() throws Exception {
        var mapper = JsonMapper.builder().build();
        var real = new PracticeDefinitionValidator(
                JsonMapper.builder().build(),
                new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC()),
                new PracticeItemOptions(new ItemDescriptorRegistry(
                        List.of(new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor()))));
        JsonNode seeded;
        try (var input = Objects.requireNonNull(
                getClass().getResourceAsStream("/db/practice-retired/seeded-definitions.json"))) {
            seeded = mapper.readTree(input);
        }
        var kind = new ItemKind("scm.pull_request");
        for (var entry : seeded.properties()) {
            var restored = (ObjectNode) entry.getValue().deepCopy();
            // The seeds pin the contract of release 1.0. Bringing one back is an edit, which saves the current one.
            ((ObjectNode) restored.path("reads")).put("contract", "3.2.0");
            if (entry.getKey().equals("review-thoroughness")) {
                // It listens for an event of another kind of work, so it never ran. Bringing it back needs a valid
                // event.
                assertThatThrownBy(() -> real.validate(kind, mapper.treeToValue(restored, PracticeDefinition.class)))
                        .hasMessage("Choose review events offered for this item kind.");
                ((ObjectNode) restored.path("reviewOn")).putArray("events").add("scm.pull_request.opened");
            }
            var retired = restored.deepCopy();
            ((ObjectNode) retired.path("reviewedBy")).put("by", "NOBODY");
            ((ObjectNode) retired.path("reviewedBy"))
                    .withArray("limits")
                    .addObject()
                    .put("code", "RETIRED_SEEDED_PRACTICE")
                    .put("description", "Retired in 1.0.");

            assertThatCode(() -> real.validate(kind, mapper.treeToValue(retired, PracticeDefinition.class)))
                    .as(entry.getKey())
                    .doesNotThrowAnyException();
            assertThatCode(() -> real.validate(kind, mapper.treeToValue(restored, PracticeDefinition.class)))
                    .as(entry.getKey())
                    .doesNotThrowAnyException();
        }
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
                null,
                true,
                original.guidance(),
                null);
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
                null,
                true,
                original.guidance(),
                null);
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), unsupported))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseEventsAndRolesThatTheExactItemDescriptorDoesNotOffer() {
        var registered = new PracticeDefinitionValidator(
                JsonMapper.builder().build(),
                sources,
                new PracticeItemOptions(new ItemDescriptorRegistry(
                        List.of(new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor()))));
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
    void shouldKeepTheScriptAndReadsWhenPeopleReviewThePractice() {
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
                "export default {};",
                null,
                false,
                original.guidance(),
                null);
        // Every reviewer keeps the script and reads, so choosing Hephaestus again restores them.
        assertThatNoException().isThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), people));
    }

    @Test
    void shouldValidateTheScanSourcesSeparatelyFromTheItemSources() {
        enableScan(true);
        var definition = withScan(scanReads("3.2.0", ReadNeed.COMPLETE));
        validator.validate(new ItemKind("scm.pull_request"), definition);
        assertThat(definition.reads().sources())
                .extracting(PracticeReadSource::source)
                .containsExactly(new SourceKind("scm.pull-request.core"));
        assertThat(Objects.requireNonNull(definition.scan()).reads().sources())
                .extracting(PracticeReadSource::source)
                .containsExactly(new SourceKind("scm.repository.tree"));
    }

    @Test
    void shouldRejectARequiredItemSourceInTheScanReadRequirements() {
        enableScan(true);
        var definition = withScan(DefinitionTestFixtures.definition().reads());
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("item kind");
    }

    @Test
    void shouldRequireTheCurrentContractForTheScanSources() {
        enableScan(true);
        var definition = withScan(scanReads("1.3.0", ReadNeed.COMPLETE));
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("current source contract");
    }

    @Test
    void shouldRejectCompleteScanReadsWhenTheSourceSupportsOnlyPartialCapture() {
        enableScan(false);
        var definition = withScan(scanReads("3.2.0", ReadNeed.COMPLETE));
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("complete capture");
    }

    @Test
    void shouldRejectAnAutomatedScanWithOnlyOptionalContext() {
        enableScan(true);
        var definition = withScan(scanReads("3.2.0", ReadNeed.OPTIONAL));
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("required read source");
    }

    @Test
    void shouldAcceptOrderedQuestionsThatEachAskOneThing() {
        var definition = DefinitionTestFixtures.withQuestions(
                DefinitionTestFixtures.definition(),
                List.of(
                        new PracticeQuestion("names-change", "Does the description name the change?"),
                        new PracticeQuestion("names-risk", "Does it name a risk of the change?")));
        assertThatNoException().isThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedQuestions")
    void shouldRefuseQuestionsThatCannotEachBeAskedOnTheirOwn(
            String why, List<PracticeQuestion> questions, String message) {
        var definition = DefinitionTestFixtures.withQuestions(DefinitionTestFixtures.definition(), questions);
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    static Stream<Arguments> refusedQuestions() {
        var ask = "Does the description name the change?";
        return Stream.of(
                Arguments.of(
                        "more than three",
                        List.of(
                                new PracticeQuestion("a", ask),
                                new PracticeQuestion("b", ask),
                                new PracticeQuestion("c", ask),
                                new PracticeQuestion("d", ask)),
                        "at most 3"),
                Arguments.of("a key with capitals", List.of(new PracticeQuestion("Names", ask)), "key of lowercase"),
                Arguments.of(
                        "two questions with one key",
                        List.of(new PracticeQuestion("names", ask), new PracticeQuestion("names", ask)),
                        "its own key"),
                Arguments.of("a blank question", List.of(new PracticeQuestion("names", " ")), "for the question"),
                Arguments.of(
                        "a question of no-break spaces",
                        List.of(new PracticeQuestion("names", "\u00a0")),
                        "for the question"),
                Arguments.of(
                        "a question on two lines",
                        List.of(new PracticeQuestion("names", "Does it name the change?\nAnd why?")),
                        "on one line"));
    }

    @Test
    void shouldRefuseQuestionsOnAPracticeThatScansFiles() {
        enableScan(true);
        var definition = DefinitionTestFixtures.withQuestions(
                withScan(scanReads("3.2.0", ReadNeed.COMPLETE)),
                List.of(new PracticeQuestion("names", "Does the file name its purpose?")));
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("scans files cannot have questions");
    }

    /** A question session answers from the brief alone, and no brief holds what a session reads only with tools. */
    @Test
    void shouldRefuseQuestionsOnAPracticeThatReadsASourceThatOnlyToolsRead() {
        var checkout = new SourceKind("scm.repository.tree");
        when(catalog.sourcesFor("scm.pull_request"))
                .thenReturn(Set.of(new SourceKind("scm.pull-request.core"), checkout));
        when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(
                        List.of(), List.of(), Set.of(), Set.of(), Set.of(), Set.of(checkout), false));
        var readsCheckout = withReads(
                DefinitionTestFixtures.definition(),
                new PracticeReads(
                        "3.2.0",
                        List.of(
                                new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED),
                                new PracticeReadSource(checkout, ReadNeed.OPTIONAL))));
        var question = List.of(new PracticeQuestion("names-change", "Does the description name the change?"));

        assertThatNoException().isThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), readsCheckout));
        assertThatThrownBy(() -> validator.validate(
                        new ItemKind("scm.pull_request"),
                        DefinitionTestFixtures.withQuestions(readsCheckout, question)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "A practice that reads the repository files cannot have questions. Remove the questions or the repository files.");
    }

    @Test
    void shouldRefuseQuestionsOnAPracticeThatHasItsOwnScript() {
        var definition = DefinitionTestFixtures.withQuestions(
                DefinitionTestFixtures.definition(
                        new ItemKind("scm.pull_request"),
                        "Describe the change",
                        "Explain the change and its purpose.",
                        "export default {};"),
                List.of(new PracticeQuestion("names-change", "Does the description name the change?")));
        assertThatThrownBy(() -> validator.validate(new ItemKind("scm.pull_request"), definition))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "A practice that has its own script cannot have questions. Remove the script or the questions.");
    }

    private void enableScan(boolean supportsComplete) {
        when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(
                        List.of(), List.of(), Set.of(), Set.of(), Set.of(new ItemKind("scm.file")), Set.of(), false));
        lenient().when(catalog.sourcesFor("scm.file")).thenReturn(Set.of(new SourceKind("scm.repository.tree")));
        var source = mock(SourceContract.class);
        lenient()
                .when(sources.requireSource(new SourceKind("scm.repository.tree")))
                .thenReturn(source);
        lenient().when(source.completenessPolicy()).thenReturn(new CompletenessPolicy(supportsComplete, true, true));
    }

    private static PracticeReads scanReads(String contract, ReadNeed need) {
        return new PracticeReads(
                contract, List.of(new PracticeReadSource(new SourceKind("scm.repository.tree"), need)));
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
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    private static PracticeDefinition withScan(PracticeReads reads) {
        var original = DefinitionTestFixtures.definition();
        return new PracticeDefinition(
                original.name(),
                new ReviewOn(List.of(), Map.of()),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                new ScanDefinition(new ItemKind("scm.file"), List.of("**/*.ts"), List.of(), List.of("**/*"), reads),
                original.lineNotes(),
                original.guidance(),
                null);
    }
}
