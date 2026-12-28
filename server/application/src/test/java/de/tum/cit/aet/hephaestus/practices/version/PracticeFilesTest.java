package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeFilesTest extends BaseUnitTest {
    /** {@code McpRequestSizeFilter} has the limit, and its own test sends a request of this size. */
    private static final int MCP_REQUEST_BYTES = 2 * 1024 * 1024;

    private static final Map<String, String> PACKAGE = Map.of(
            "workflow.json",
            "{\"format\":\"hephaestus.workflow/1\",\"name\":\"Hand-off\",\"runsTogether\":true,"
                    + "\"steps\":[{\"name\":\"read-linked-issue\",\"kind\":\"READ\",\"label\":\"Reading the linked issue\"}],"
                    + "\"practices\":{\"names-issue\":{\"itemKind\":\"scm.pull_request\",\"modelPurposes\":[]}}}",
            "workflow.ts",
            "export {};\n",
            "prompts/check.md",
            "Read the issue.\n");

    private final JsonMapper json = JsonMapper.builder().build();
    private final PracticeDefinitionValidator validator = new PracticeDefinitionValidator(
            new ClasspathSourceCatalogRegistry(json, Clock.systemUTC()),
            new ItemDescriptorRegistry(List.of(
                    new PullRequestItemDescriptor(),
                    new PullRequestReviewItemDescriptor(),
                    new IssueItemDescriptor(),
                    new FileItemDescriptor(),
                    new RepositoryItemDescriptor(),
                    new ThreadItemDescriptor(),
                    new DocumentItemDescriptor())));
    private final PracticeFiles files = new PracticeFiles(json, validator);
    private final BundledPracticeCatalogLoader catalog = new BundledPracticeCatalogLoader(json, validator);

    @Test
    void shouldParseEveryBundledPracticeBackToAnEqualDefinition() {
        var practices = offered();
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
        for (var practice : offered()) {
            var written = files.write(practice.definition());
            var again = files.write(
                    Objects.requireNonNull(files.read(practice.slug(), written).document()));
            assertThat(again).as(practice.slug()).isEqualTo(written);
        }
    }

    /** The export of a version from before workflows still shows its script, and no folder brings one back. */
    @Test
    void shouldExportAStoredScriptAndRefuseItInAFolder() {
        var stored = offered().getFirst().definition();
        var folder = files.write(new CatalogPracticeDocument(
                stored.kind(),
                stored.groupSlug(),
                DefinitionTestFixtures.withScript(stored.definition(), "export default {};")));
        assertThat(folder).containsEntry("script.ts", "export default {};");

        assertThat(problems(folder)).singleElement().satisfies(problem -> {
            assertThat(problem.file()).isEqualTo("script.ts");
            assertThat(problem.message()).startsWith("Practice scripts are now workflows.");
        });
    }

    @Test
    void shouldRoundTripFieldsThatNoBundledPracticeUses() {
        var practice = offered().getFirst();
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
        // A scan or a practice that reads the repository files cannot have questions.
        var checkout = new SourceKind("scm.repository.tree");
        var practice = offered().stream()
                .filter(candidate -> candidate.definition().definition().scan() == null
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
        var practice = offered().getFirst();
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
    void shouldRoundTripTheWorkflowPackageOfAPractice() {
        var document = offered().getFirst().definition();
        var workflow = new FolderWorkflow("hand-off", "names-issue", PACKAGE);

        var written = files.write(document, workflow);
        var read = files.read("a-practice", written);

        assertThat(written).containsKeys("workflow/workflow.json", "workflow/workflow.ts", "workflow/prompts/check.md");
        assertThat(read.problems()).isEmpty();
        assertThat(read.document()).isEqualTo(document);
        assertThat(read.workflow()).isEqualTo(workflow);
    }

    @Test
    void shouldRefuseAPackageThatIsIncompleteOrThatNobodyNames() {
        var document = offered().getFirst().definition();
        var unnamed = bundled();
        PACKAGE.forEach((path, text) -> unnamed.put("workflow/" + path, text));
        assertThat(problems(unnamed))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple("workflow/workflow.json", "WORKFLOW_MISSING"));

        assertThat(problems(files.write(document, new FolderWorkflow("hand-off", "names-issue", Map.of()))))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple(PracticeFiles.PRACTICE, "WORKFLOW_MISSING"));
        assertThat(problems(files.write(document, new FolderWorkflow("Hand off", "names-issue", PACKAGE))))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple(PracticeFiles.PRACTICE, "FIELD_INVALID"));

        var stray = new HashMap<>(files.write(document, new FolderWorkflow("hand-off", "names-issue", PACKAGE)));
        stray.put("workflow/README.md", "Read me.");
        assertThat(problems(stray))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple("workflow/workflow.json", "FILE_INVALID"));
    }

    /** The text has only quotes and line ends, the longest that JSON requires for a practice that can be saved. */
    @Test
    void shouldFitTheLargestPracticeInOneMcpRequestThatEscapesOnlyWhatJsonRequires() {
        var document = offered().getFirst().definition();
        var largest = largest(document, "\"\n");
        var folder = files.write(document, largest);
        files.requireSavable(document, largest.files());
        var read = files.read("a-practice", folder);
        assertThat(read.problems()).isEmpty();
        assertThat(read.workflow()).isEqualTo(largest);
        assertThat(json.writeValueAsBytes(request(folder)).length).isBetween(1_500_000, MCP_REQUEST_BYTES);

        var over = new HashMap<>(largest.files());
        over.merge("workflow.ts", " ".repeat(1024), String::concat);
        assertThatThrownBy(() -> files.requireSavable(document, over))
                .hasMessageContaining("within 768 KiB")
                .hasMessageContaining("769 KiB")
                .hasMessageContaining("workflow/workflow.ts (");
        assertThat(problems(files.write(document, new FolderWorkflow("hand-off", "names-issue", over))))
                .extracting(PracticeFileProblemDTO::code)
                .containsExactly("FOLDER_TOO_LARGE");
    }

    /** A real practice in German, repeated up to the limit, from a client that writes only ASCII. */
    @Test
    void shouldFitARealPracticeOfTheLargestSizeFromAClientThatWritesOnlyAscii() {
        var document = offered().getFirst().definition();
        var text = document.definition().criteria() + "\nPrüfe, ob die Änderung für andere verständlich ist.\n";
        var folder = files.write(document, largest(document, text));

        var ascii = JsonMapper.builder(JsonFactory.builder()
                        .enable(JsonWriteFeature.ESCAPE_NON_ASCII)
                        .build())
                .build();
        assertThat(ascii.writeValueAsString(request(folder)).length()).isBetween(780_000, MCP_REQUEST_BYTES);
    }

    /** The same conditions in one line of YAML are shorter than the lines that an export writes for them. */
    @Test
    void shouldRefuseAFolderWithinTheLimitWhoseExportIsLarger() {
        var document = offered().getFirst().definition();
        var folder = new HashMap<>(files.write(document, largest(document, "x")));
        var events = json.valueToTree(document.definition().reviewOn()).toString();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE)
                        .replaceFirst("(?s)\nreviewOn:.*?\n(?=\\w)", "\nreviewOn: " + events + "\n"));
        long spare = PracticeFiles.MAX_BYTES
                - folder.values().stream().mapToLong(PracticeFilesTest::bytes).sum();
        folder.merge("workflow/workflow.ts", "x".repeat((int) spare), String::concat);

        assertThat(problems(folder)).extracting(PracticeFileProblemDTO::code).containsExactly("FOLDER_TOO_LARGE");
    }

    @Test
    void shouldCountTheFolderAsItIsSavedAndNotItsWindowsLineEnds() {
        var document = offered().getFirst().definition();
        var folder = files.write(document, largest(document, "x\n"));
        var windows = new HashMap<>(folder);
        windows.replaceAll((path, text) -> text.replace("\n", "\r\n"));

        assertThat(windows.values().stream().mapToLong(PracticeFilesTest::bytes).sum())
                .isGreaterThan(PracticeFiles.MAX_BYTES);
        assertThat(files.read("a-practice", windows)).isEqualTo(files.read("a-practice", folder));
    }

    /** YAML writes a key of only digits in quotes, so it is longer than each other key. */
    @Test
    void shouldLeaveRoomForTheLongestGroupAndKeysWithTheirQuotes() {
        var document = offered().getFirst().definition();
        var digits = "1".repeat(64);
        var moved = new CatalogPracticeDocument(document.kind(), digits, document.definition());
        long rest = files.write(moved, new FolderWorkflow(digits, digits, PACKAGE)).values().stream()
                .mapToLong(PracticeFilesTest::bytes)
                .sum();
        var full = new HashMap<>(PACKAGE);
        full.merge("workflow.ts", "x".repeat((int) (PracticeFiles.MAX_BYTES - rest)), String::concat);
        files.requireSavable(document, full);

        full.merge("workflow.ts", "x", String::concat);
        assertThatThrownBy(() -> files.requireSavable(document, full)).hasMessageContaining("within 768 KiB");
    }

    @Test
    void shouldRefuseControlCharactersAndNameThePlace() {
        var document = offered().getFirst().definition();
        var allowed = json.<ObjectNode>valueToTree(document.definition());
        allowed.put("criteria", "One\ttwo\r\nthree");
        files.requireSavable(with(document, allowed), Map.of());

        var criteria = json.<ObjectNode>valueToTree(document.definition());
        criteria.put("criteria", "One\u0001");
        var reason = json.<ObjectNode>valueToTree(document.definition());
        ((ObjectNode) reason.get("guidance")).put("whyItMatters", "One\u0001");
        assertThatThrownBy(() -> files.requireSavable(with(document, criteria), Map.of()))
                .hasMessage("Remove the control characters and the invalid Unicode characters from Criteria.");
        assertThatThrownBy(() -> files.requireSavable(with(document, reason), Map.of()))
                .hasMessage("Remove the control characters and the invalid Unicode characters from Why it matters.");
        // Two halves of one character are no character when each is in a text of its own.
        var halves = json.<ObjectNode>valueToTree(document.definition());
        halves.putObject("appliesWhen")
                .put("otherwise", "Not for this work.")
                .putArray("anyOf")
                .addObject()
                .putArray("changedPath")
                .add("\ud83d")
                .add("\ude00");
        assertThatThrownBy(() -> files.requireSavable(with(document, halves), Map.of()))
                .hasMessageContaining("from Applies when.");
        assertThatThrownBy(() -> files.requireSavable(document, Map.of("workflow.ts", "\u001b")))
                .hasMessageContaining("from workflow/workflow.ts.");

        // YAML can hide such a character in an escape.
        var folder = bundled();
        folder.put(
                PracticeFiles.PRACTICE,
                file(folder, PracticeFiles.PRACTICE).replaceFirst("\nname: [^\n]*", "\nname: \"Name\\\\x01s\""));
        assertThat(problems(folder))
                .extracting(PracticeFileProblemDTO::file, PracticeFileProblemDTO::code)
                .containsExactly(tuple(PracticeFiles.PRACTICE, "FILE_INVALID"));
    }

    private CatalogPracticeDocument with(CatalogPracticeDocument document, ObjectNode definition) {
        return new CatalogPracticeDocument(
                document.kind(), document.groupSlug(), json.treeToValue(definition, PracticeDefinition.class));
    }

    /** The package that fills the folder of the practice to the last KiB with this text. */
    private FolderWorkflow largest(CatalogPracticeDocument document, String text) {
        long rest = files.write(document, new FolderWorkflow("hand-off", "names-issue", PACKAGE)).values().stream()
                .mapToLong(PracticeFilesTest::bytes)
                .sum();
        var filled = new HashMap<>(PACKAGE);
        filled.put("workflow.ts", text.repeat((int) ((PracticeFiles.MAX_BYTES - 1024 - rest) / bytes(text))));
        return new FolderWorkflow("hand-off", "names-issue", filled);
    }

    private static long bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static Map<String, Object> request(Map<String, String> folder) {
        return Map.of(
                "jsonrpc",
                "2.0",
                "id",
                1,
                "method",
                "tools/call",
                "params",
                Map.of("name", "save_practice_draft", "arguments", Map.of("slug", "a-practice", "files", folder)));
    }

    /** The practices that the catalog offers, each without its package. */
    private List<BundledPracticeCatalog.BundledEntry<CatalogPracticeDocument>> offered() {
        return catalog.catalog().practices().stream()
                .map(entry -> new BundledPracticeCatalog.BundledEntry<>(
                        entry.slug(),
                        new CatalogPracticeDocument(
                                entry.definition().kind(),
                                entry.definition().groupSlug(),
                                entry.definition().definition()),
                        entry.position()))
                .toList();
    }

    private Map<String, String> bundled() {
        var practice = offered().getFirst();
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
