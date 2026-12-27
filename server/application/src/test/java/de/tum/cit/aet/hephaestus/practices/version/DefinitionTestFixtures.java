package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeDefinitionInputDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

public final class DefinitionTestFixtures {
    private DefinitionTestFixtures() {}

    public static PracticeDefinitionInputDTO authoring(PracticeDefinition definition) {
        return JsonMapper.builder().build().convertValue(definition, PracticeDefinitionInputDTO.class);
    }

    public static PracticeDefinition definition() {
        return definition("Describe the change", "Explain the change and its purpose.");
    }

    public static PracticeDefinition definition(String name, String criteria) {
        return new PracticeDefinition(
                name,
                new ReviewOn(List.of(new ItemEventName("scm.pull_request.opened")), Map.of()),
                null,
                AboutRole.AUTHOR,
                new PracticeReads(
                        "3.2.0",
                        List.of(new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                criteria,
                null,
                null,
                true,
                new PracticeGuidance(
                        "Makes the change clear.",
                        "The description explains the purpose.",
                        "You explain each change.",
                        null,
                        null),
                null);
    }

    /** A practice for a submitted team board: a member requests its review, so it names no event and no person. */
    public static PracticeDefinition teamBoard() {
        return new PracticeDefinition(
                "Show the decision path",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                new PracticeReads(
                        "3.2.0",
                        List.of(new PracticeReadSource(new SourceKind("team.work.elements"), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Each decision on the board names the step that leads to it.",
                null,
                null,
                false,
                new PracticeGuidance(null, null, null, null, null),
                null);
    }

    /** A practice for a board that a member captured for a private review: it names no event and no person. */
    public static PracticeDefinition capturedBoard() {
        return new PracticeDefinition(
                "Show the decision path",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                new PracticeReads(
                        "3.2.0",
                        List.of(new PracticeReadSource(new SourceKind("design.work.elements"), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Each decision on the board names the step that leads to it.",
                null,
                null,
                false,
                new PracticeGuidance(null, null, null, null, null),
                null);
    }

    /**
     * The definition with another reviewer and no human reason: {@code NOBODY} stops the practice, and
     * {@code HEPHAESTUS} starts it again.
     */
    public static PracticeDefinition reviewedBy(PracticeDefinition original, ReviewedByKind by) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                new ReviewedBy(by, null, List.of()),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition rename(PracticeDefinition original, String name) {
        return edit(original, name, original.criteria());
    }

    public static PracticeDefinition withCriteria(PracticeDefinition original, String criteria) {
        return edit(original, original.name(), criteria);
    }

    private static PracticeDefinition edit(PracticeDefinition original, String name, String criteria) {
        return new PracticeDefinition(
                name,
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                criteria,
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition definition(ItemKind kind, String name, String criteria, @Nullable String script) {
        String event = switch (kind.value()) {
            case "docs.document" -> "published";
            case "chat.thread" -> "settled";
            default -> "opened";
        };
        String source = switch (kind.value()) {
            case "scm.pull_request", "scm.pull_request_review" -> "scm.pull-request.core";
            case "scm.issue" -> "scm.issue.core";
            case "chat.thread" -> "slack.conversation.thread";
            case "docs.document" -> "docs.document.core";
            case "scm.file", "scm.repository" -> "scm.repository.tree";
            default -> throw new IllegalArgumentException("Unsupported fixture kind");
        };
        return new PracticeDefinition(
                name,
                new ReviewOn(List.of(new ItemEventName(kind.value() + "." + event)), Map.of()),
                null,
                kind.value().equals("scm.file") || kind.value().equals("scm.repository") ? null : AboutRole.AUTHOR,
                new PracticeReads("3.2.0", List.of(new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                criteria,
                script,
                null,
                kind.value().equals("scm.pull_request"),
                new PracticeGuidance(null, null, null, null, null),
                null);
    }

    private static @Nullable ScanDefinition scanOn(@Nullable ScanDefinition scan, String contract) {
        if (scan == null) return null;
        return new ScanDefinition(
                scan.itemKind(),
                scan.include(),
                scan.exclude(),
                scan.context(),
                new PracticeReads(contract, scan.reads().sources()));
    }

    /** The same sources, with the pins of the item and of the scan at the current contract. */
    public static PracticeDefinition onCurrentContract(PracticeDefinition original) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                new PracticeReads("3.2.0", original.reads().sources()),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                scanOn(original.scan(), "3.2.0"),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    /** The definition as an instance saved it before source contract 3.2.0: the same sources, the predecessor pin. */
    public static PracticeDefinition onPredecessorContract(PracticeDefinition original) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                new PracticeReads("3.0.0", original.reads().sources()),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                scanOn(original.scan(), "3.0.0"),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition withAbout(PracticeDefinition original, @Nullable AboutRole about) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                about,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition withReviewOn(PracticeDefinition original, ReviewOn reviewOn) {
        return new PracticeDefinition(
                original.name(),
                reviewOn,
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition withLineNotes(PracticeDefinition original, boolean lineNotes) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                lineNotes,
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition withScript(PracticeDefinition original, String script) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                script,
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                original.questions());
    }

    public static PracticeDefinition withQuestions(
            PracticeDefinition original, @Nullable List<PracticeQuestion> questions) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                questions);
    }

    /** What the package of {@link #workflowFiles} reads, equal to the sources of {@link #definition()}. */
    public static final String WORKFLOW_READS =
            "{\"contract\":\"3.2.0\",\"sources\":[{\"source\":\"scm.pull-request.core\",\"need\":\"REQUIRED\"}]}";

    /** A package that checks the practices {@code names-issue} and {@code verify}. */
    public static Map<String, String> workflowFiles(String prompt, String kind, String reads) {
        var part = "{\"itemKind\":\"" + kind + "\",\"modelPurposes\":%s,\"reads\":" + reads + "}";
        return Map.of(
                "workflow.json",
                "{\"format\":\"hephaestus.workflow/1\",\"name\":\"Hand-off\",\"runsTogether\":true,"
                        + "\"steps\":[{\"name\":\"read-linked-issue\",\"label\":\"Reading the linked issue\"}],"
                        + "\"practices\":{\"names-issue\":" + part.formatted("[\"check\"]") + ",\"verify\":"
                        + part.formatted("[]") + "}}",
                "workflow.ts",
                "export {};\n",
                "prompts/check.md",
                prompt);
    }
}
