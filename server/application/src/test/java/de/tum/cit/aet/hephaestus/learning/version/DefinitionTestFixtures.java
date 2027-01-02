package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeDefinitionInputDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.testconfig.PracticeKinds;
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
                new ReviewOn(List.of("opened"), Map.of()),
                null,
                AboutRole.AUTHOR,
                new PracticeReads(
                        List.of(new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                criteria,
                null,
                true,
                new PracticeGuidance(
                        "Makes the change clear.",
                        "The description explains the purpose.",
                        "You explain each change.",
                        null,
                        null));
    }

    /** A practice for a board that a member captured for a private review: it names no event and no person. */
    public static PracticeDefinition capturedBoard() {
        return new PracticeDefinition(
                "Show the decision path",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                new PracticeReads(
                        List.of(new PracticeReadSource(new SourceKind("design.work.elements"), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Each decision on the board names the step that leads to it.",
                null,
                false,
                new PracticeGuidance(null, null, null, null, null));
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
                original.commentAtPlace(),
                original.guidance());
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
                original.commentAtPlace(),
                original.guidance());
    }

    public static PracticeDefinition definition(ItemKind kind, String name, String criteria, @Nullable String script) {
        String event = switch (PracticeKinds.of(kind).value()) {
            case "document" -> "published";
            case "thread" -> "settled";
            case "review" -> "submitted";
            default -> "opened";
        };
        String source = switch (PracticeKinds.of(kind).value()) {
            case "pull_request", "review" -> "scm.pull-request.core";
            case "issue" -> "scm.issue.core";
            case "thread" -> "slack.conversation.thread";
            case "document" -> "docs.document.core";
            default -> throw new IllegalArgumentException("Unsupported fixture kind");
        };
        return new PracticeDefinition(
                name,
                new ReviewOn(List.of(event), Map.of()),
                null,
                AboutRole.AUTHOR,
                new PracticeReads(List.of(new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED))),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                criteria,
                script,
                kind.isChange(),
                new PracticeGuidance(null, null, null, null, null));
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
                original.commentAtPlace(),
                original.guidance());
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
                original.commentAtPlace(),
                original.guidance());
    }

    public static PracticeDefinition withCommentAtPlace(PracticeDefinition original, boolean commentAtPlace) {
        return new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                commentAtPlace,
                original.guidance());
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
                original.commentAtPlace(),
                original.guidance());
    }

    /** A workflow with its prompt. */
    public static Map<String, String> workflowFiles(String prompt) {
        return Map.of("workflow.ts", """
                export const meta = {name: "Hand-off", phases: [{title: "Reading the linked issue"}]};
                export default async () => ({status: "MET"});
                // %s
                """.formatted(prompt.replace("\n", "\n// ")));
    }
}
