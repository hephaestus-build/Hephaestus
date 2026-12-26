package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.catalog.ShippedCatalogFixture;
import de.tum.cit.aet.hephaestus.practices.definition.DefinitionSize;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeFilesTest extends BaseUnitTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final PracticeDefinitionValidator validator = new PracticeDefinitionValidator(
            json,
            new ClasspathSourceCatalogRegistry(json, Clock.systemUTC()),
            new PracticeItemOptions(new ItemDescriptorRegistry(List.of(
                    new PullRequestItemDescriptor(),
                    new PullRequestReviewItemDescriptor(),
                    new IssueItemDescriptor(),
                    new FileItemDescriptor(),
                    new RepositoryItemDescriptor(),
                    new ThreadItemDescriptor(),
                    new DocumentItemDescriptor()))));
    private final PracticeFiles files = new PracticeFiles(json, validator);
    private final BundledPracticeCatalogLoader catalog = new BundledPracticeCatalogLoader(json, validator);

    @Test
    void shouldParseEveryBundledPracticeBackToAnEqualDefinition() {
        var practices = catalog.catalog().practices();
        assertThat(practices).isNotEmpty();
        for (var practice : practices) {
            var written = files.write(practice.definition());
            var read = files.read(practice.slug(), written);
            assertThat(read.problems()).as(practice.slug()).isEmpty();
            assertThat(read.document()).as(practice.slug()).isEqualTo(practice.definition());
        }
    }

    @Test
    void shouldWriteTheSameFilesAgainFromAParsedFolder() {
        for (var practice : catalog.catalog().practices()) {
            var written = files.write(practice.definition());
            var again = files.write(
                    Objects.requireNonNull(files.read(practice.slug(), written).document()));
            assertThat(again).as(practice.slug()).isEqualTo(written);
        }
    }

    @Test
    void shouldRoundTripFieldsThatNoBundledPracticeUses() {
        var practice = catalog.catalog().practices().getFirst();
        ObjectNode tree = json.valueToTree(practice.definition().definition());
        tree.putNull("about");
        // Text that a YAML writer could leave bare as a number or a boolean.
        tree.put("name", "1e3");
        ((ObjectNode) tree.get("guidance")).put("goingWell", ".inf");
        ((ObjectNode) tree.get("guidance")).put("whyItMatters", "yes");
        ((ObjectNode) tree.get("reviewedBy"))
                .putArray("limits")
                .addObject()
                .put("code", "private-history")
                .put("description", "The review cannot read history before the repository was connected.");
        var document = new CatalogPracticeDocument(
                practice.definition().kind(), null, json.treeToValue(tree, PracticeDefinition.class));

        var read = files.read(practice.slug(), files.write(document));

        assertThat(read.problems()).isEmpty();
        assertThat(read.document()).isEqualTo(document);
    }

    @Test
    void shouldRoundTripTheQuestionsInTheirOrder() {
        // A scan, a practice with its own script, or one that reads the repository files cannot have questions.
        var checkout = new SourceKind("scm.repository.tree");
        var practice = catalog.catalog().practices().stream()
                .filter(candidate -> candidate.definition().definition().scan() == null
                        && candidate.definition().definition().script() == null
                        && candidate.definition().definition().reads().sources().stream()
                                .noneMatch(read -> read.source().equals(checkout)))
                .findFirst()
                .orElseThrow();
        ObjectNode tree = json.valueToTree(practice.definition().definition());
        var questions = tree.putArray("questions");
        questions.addObject().put("key", "names-change").put("text", "Does the description name the change?");
        // Text that a YAML writer could misread as a mapping or a boolean.
        questions.addObject().put("key", "says-why").put("text", "Does it say why: yes or no?");
        questions.addObject().put("key", "no").put("text", "no");
        var document = new CatalogPracticeDocument(
                practice.definition().kind(), null, json.treeToValue(tree, PracticeDefinition.class));

        var read = files.read(practice.slug(), files.write(document));

        assertThat(read.problems()).isEmpty();
        assertThat(read.document()).isEqualTo(document);
        assertThat(Objects.requireNonNull(read.document()).definition().questions())
                .extracting(PracticeQuestion::key)
                .containsExactly("names-change", "says-why", "no");
    }

    @Test
    void shouldKeepATrailingNewlineOfTheCriteria() {
        var practice = catalog.catalog().practices().getFirst();
        ObjectNode tree = json.valueToTree(practice.definition().definition());
        tree.put("criteria", tree.get("criteria").asString() + "\n");
        var document = new CatalogPracticeDocument(
                practice.definition().kind(), null, json.treeToValue(tree, PracticeDefinition.class));

        assertThat(files.read(practice.slug(), files.write(document)).document())
                .isEqualTo(document);
    }

    @Test
    void shouldNameAMissingKey() {
        var folder = bundled();
        folder.put(PracticeFiles.PRACTICE, file(folder, PracticeFiles.PRACTICE).replaceFirst("\nname: [^\n]*", ""));

        assertThat(problems(folder))
                .extracting(PracticeFileProblemDTO::code, PracticeFileProblemDTO::message)
                .containsExactly(tuple("KEY_MISSING", "Add the key name."));
    }

    @Test
    void shouldPlaceAnInvalidKindOnItsLineInsteadOfFailingTheRequest() {
        var folder = bundled();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE).replaceFirst("\nkind: [^\n]*", "\nkind: Pull Request"));

        assertThat(problems(folder))
                .extracting(PracticeFileProblemDTO::code, PracticeFileProblemDTO::line)
                .containsExactly(tuple("FIELD_INVALID", 4));
    }

    @Test
    void shouldExplainAValueOfTheWrongShapeWithoutAClassName() {
        var folder = bundled();
        var text = file(folder, PracticeFiles.PRACTICE);
        int start = text.indexOf("\nreads:");
        int end = text.indexOf("\nreviewedBy:");
        folder.put(PracticeFiles.PRACTICE, text.substring(0, start) + "\nreads: 3" + text.substring(end));

        assertThat(problems(folder)).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("FIELD_INVALID");
            assertThat(problem.message()).doesNotContain("de.tum");
        });
    }

    @Test
    void shouldRefuseADuplicateKeyAndAnAlias() {
        var duplicate = bundled();
        duplicate.put(
                PracticeFiles.PRACTICE,
                file(duplicate, PracticeFiles.PRACTICE).replaceFirst("\nname: ", "\nname: First\nname: "));
        assertThat(problems(duplicate)).extracting(PracticeFileProblemDTO::code).containsExactly("YAML_INVALID");

        var alias = bundled();
        alias.put(
                PracticeFiles.PRACTICE,
                file(alias, PracticeFiles.PRACTICE).replaceFirst("\nname: [^\n]*", "\nname: *anchor"));
        assertThat(problems(alias)).extracting(PracticeFileProblemDTO::code).containsExactly("YAML_INVALID");
    }

    @Test
    void shouldRefuseDeepNestingAsYamlInsteadOfFailingTheRequest() {
        var folder = bundled();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE).replaceFirst("\nname: [^\n]*", "\nname: " + "[".repeat(600)));

        assertThat(problems(folder)).extracting(PracticeFileProblemDTO::code).containsExactly("YAML_INVALID");
    }

    @Test
    void shouldPlaceAGuideProblemOnTheGuideAndRefuseAnUnusedFigure() {
        var missing = bundled();
        missing.put(PracticeFiles.GUIDE, file(missing, PracticeFiles.GUIDE) + "\n\n![A step](figures/not-there.svg)\n");
        assertThat(problems(missing))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple(PracticeFiles.GUIDE, "FILE_INVALID"));

        var unused = bundled();
        unused.put("figures/spare.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        assertThat(problems(unused))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple("figures/spare.svg", "FIGURE_UNUSED"));
    }

    @Test
    void shouldPlaceAnUnknownKeyOnItsLine() {
        var folder = bundled();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE).replaceFirst("\nname: ", "\nseverity: high\nname: "));

        assertThat(problems(folder))
                .containsExactly(new PracticeFileProblemDTO(
                        PracticeFiles.PRACTICE, 3, 1, "UNKNOWN_KEY", "Remove the key severity."));
    }

    @Test
    void shouldRefuseANewerFormat() {
        var folder = bundled();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE).replace(PracticeFiles.FORMAT, "hephaestus.practice/2"));

        assertThat(problems(folder))
                .extracting(PracticeFileProblemDTO::code, PracticeFileProblemDTO::line)
                .containsExactly(tuple("FORMAT_UNSUPPORTED", 2));
    }

    @Test
    void shouldRefuseFrontMatterThatIsNotYaml() {
        var folder = bundled();
        folder.put(PracticeFiles.PRACTICE, "---\nname: [unclosed\n---\nCriteria.\n");

        assertThat(problems(folder)).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("YAML_INVALID");
            assertThat(problem.line()).isNotNull();
        });
    }

    @Test
    void shouldRefuseAFolderWithoutFrontMatter() {
        assertThat(problems(Map.of(PracticeFiles.PRACTICE, "Criteria only.\n")))
                .extracting(PracticeFileProblemDTO::code)
                .containsExactly("FRONT_MATTER_MISSING");
    }

    @Test
    void shouldRefuseAnUnknownFileAndAnInvalidFolderName() {
        var folder = bundled();
        folder.put("notes.txt", "draft");

        assertThat(files.read("Not A Slug", folder).problems())
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactlyInAnyOrder(
                        tuple(PracticeFiles.PRACTICE, "SLUG_INVALID"), tuple("notes.txt", "UNKNOWN_FILE"));
    }

    @Test
    void shouldRefuseADescriptionWithoutItsVisual() {
        var folder = bundled();
        folder.remove(PracticeFiles.VISUAL);

        assertThat(problems(folder))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple(PracticeFiles.PRACTICE, "VISUAL_MISSING"));
    }

    @Test
    void shouldReportTheValidatorsReasonForADefinitionThatTheWebAppWouldRefuse() {
        var folder = bundled();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE).replaceFirst("\nname: [^\n]*", "\nname: ab"));

        assertThat(problems(folder)).extracting(PracticeFileProblemDTO::code).containsExactly("DEFINITION_INVALID");
    }

    @Test
    void shouldPlaceAnInvalidFigureOnTheFiguresOwnFile() {
        var folder = bundled();
        folder.put(PracticeFiles.GUIDE, file(folder, PracticeFiles.GUIDE) + "\n\n![A step](figures/step.svg)\n");
        folder.put("figures/step.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>");

        assertThat(problems(folder))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple("figures/step.svg", "FILE_INVALID"));
    }

    @Test
    void shouldAcceptExactlyOneMiBAndRefuseOneMoreByte() {
        var document = ShippedCatalogFixture.sized(json, DefinitionSize.MAX_BYTES);
        assertThat(json.writeValueAsBytes(document.definition())).hasSize(1_048_576);
        validator.validate(document.kind(), document.definition());
        assertThat(files.read("large", files.write(document)).document()).isEqualTo(document);
        var large = ShippedCatalogFixture.sized(json, DefinitionSize.MAX_BYTES + 1);
        assertThatThrownBy(() -> validator.validate(large.kind(), large.definition()))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("1048577")
                .hasMessageContaining("1048576");
        assertThatThrownBy(() -> validator.validateBundled(large.kind(), large.definition()))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("1048577");
        assertThat(problems(files.write(large)))
                .extracting(PracticeFileProblemDTO::code)
                .containsExactly("DEFINITION_INVALID");
    }

    @Test
    void shouldCheckBytesAndCountBeforeParsing() {
        var exact = "ä".repeat(PracticeFiles.MAX_FILE_BYTES / 2);
        assertThat(problems(Map.of("practice.md", exact + "x")))
                .extracting(PracticeFileProblemDTO::code)
                .contains("FILE_TOO_LARGE");
        assertThat(problems(Map.of("practice.md", exact, "guide.md", "x")))
                .extracting(PracticeFileProblemDTO::code)
                .containsExactly("FOLDER_TOO_LARGE");
        var folder = new HashMap<String, String>();
        for (int i = 0; i <= PracticeFiles.MAX_FILES; i++) folder.put("file" + i, "x");
        assertThat(problems(folder)).extracting(PracticeFileProblemDTO::code).containsExactly("FOLDER_TOO_LARGE");
    }

    private Map<String, String> bundled() {
        var practice = catalog.catalog().practices().getFirst();
        return new HashMap<>(files.write(practice.definition()));
    }

    private static String file(Map<String, String> folder, String path) {
        return Objects.requireNonNull(folder.get(path), path);
    }

    private List<PracticeFileProblemDTO> problems(Map<String, String> folder) {
        var read = files.read("a-practice", folder);
        assertThat(read.document()).isNull();
        return read.problems();
    }
}
