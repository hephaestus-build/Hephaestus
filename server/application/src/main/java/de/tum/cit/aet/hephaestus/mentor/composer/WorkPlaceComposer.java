package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The server side of the work-place composer (ADR 0121): the review on the work rendered from one work-place handoff,
 * and the check of a draft against it. It reads the handoff and the public history of Hephaestus's own copies on the
 * work, and nothing else: no admission, no private read, no conversation and no personal record.
 *
 * <p>The model checks the whole package in one call, and once more when the check refused it. An {@code editOf} selects
 * a quiet correction of an earlier package shown in this turn. Only the mentor's commit can submit the checked draft.
 */
final class WorkPlaceComposer {
    private static final JsonMapper MAPPER = new JsonMapper();
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    /** The mentor's commit takes the place of the legacy composer's second tool call. */
    static final String WORK_CALL = """

            These instructions replace the publication steps above for this turn.
            Call check_package once with the complete draft and stop.
            When the schema offers editOf, use a listed feedback id to correct your earlier words on this work.
            Keep every copy in order and at its original position. Change only the words.
            Never edit because of a reply or change a comment that a person controls.
            The server submits the exact checked draft to edit_own for you at commit.
            Omit editOf for new comments or a quiet review. A refused correction never posts a new comment.
            """;

    private WorkPlaceComposer() {}

    record Tool(String name, String description, ObjectNode parameters) {}

    /**
     * One session of the review on the work.
     *
     * @param turn the admitted facts the check reads: the restable results, the witnesses and the copy forms
     * @param quotes the quotes the handoff's results cite, the only ones that may supply a link
     */
    record Session(
            String system,
            String input,
            List<Tool> tools,
            ReviewCompositionTurn turn,
            List<String> quotes,
            List<String> editTargets) {
        Session {
            tools = List.copyOf(tools);
            quotes = List.copyOf(quotes);
            editTargets = List.copyOf(editTargets);
        }
    }

    /**
     * What a check found: the checked draft, or the reasons it was refused. A refused draft is never kept.
     *
     * @param draft the review on the work the draft composes, or null when it was refused
     */
    record Check(ReviewOnWork.@Nullable ComposedReview draft, List<String> errors) {
        Check {
            errors = List.copyOf(errors);
        }
    }

    /**
     * The session of a handoff, read against the public history of the work.
     *
     * @param publicHistory Hephaestus's own earlier copies on this work, as the public history read returns them
     */
    static Session session(WorkPlaceHandoff handoff, JsonNode publicHistory) {
        return session(handoff, publicHistory, Set.of());
    }

    /**
     * The session of a handoff without the problems that the developer answered, as the legacy plan leaves them out
     * ({@link AdmittedResults#withoutAnswered}). A check of this session refuses a draft that cites one, as it refuses
     * any citation outside the session.
     *
     * @param answered the problems whose earlier feedback the developer answered before the session's cutoff
     */
    static Session session(WorkPlaceHandoff handoff, JsonNode publicHistory, Set<UUID> answered) {
        var files = new ComposerFiles(handoff.files());
        JsonNode folderIndex = files.json(SandboxLayout.MANIFEST_PATH, MAPPER).orElse(JSON.missingNode());
        JsonNode practiceIndex =
                files.json(ComposerFiles.PRACTICE_INDEX, MAPPER).orElse(JSON.arrayNode());
        var turn = OnWorkTurn.render(
                files,
                new CapturedWork(files, MAPPER),
                folderIndex,
                practiceIndex,
                AdmittedResults.withoutAnswered(handoff.results(), answered),
                handoff.onWorkCopyForms(),
                publicHistory,
                handoff.notReached(),
                PrimarySource.captured(files, folderIndex, ComposerFiles.CONTEXT_ROOT, ComposerFiles.REPOSITORY_ROOT));
        var targets = editTargets(turn, publicHistory);
        var properties = turn.toolParameters().withObject("properties");
        if (targets.isEmpty()) properties.remove("editOf");
        else properties.withObject("editOf").set("enum", MAPPER.valueToTree(targets));
        return new Session(
                ComposerPrompts.reviewSystem() + WORK_CALL,
                turn.text(),
                List.of(new Tool(PlaceTools.CHECK_PACKAGE, ReviewOnWork.TOOL_DESCRIPTION, turn.toolParameters())),
                turn,
                WorkPlaceScope.quotes(handoff),
                targets);
    }

    /** The history can contain entries that did not fit the prompt. Only a shown, still standing copy qualifies. */
    private static List<String> editTargets(ReviewCompositionTurn turn, JsonNode history) {
        var targets = new ArrayList<String>();
        for (var entry : history.path("history").path("feedback")) {
            String id = Js.string(entry.path("id"));
            if (id == null
                    || !"DELIVERED".equals(Js.string(entry.path("state")))
                    || ReviewOnWork.isTrue(entry.path("bodyUnavailable"))
                    || ReviewOnWork.isTrue(entry.path("withdrawn"))) continue;
            var witness = turn.witnesses().get("feedback:" + id);
            var copies = Js.listOf(entry.path("copies"));
            if (witness == null || !witness.eligibleForAlreadySaid() || copies.isEmpty()) continue;
            if (copies.stream()
                    .allMatch(copy -> "POSTED".equals(Js.string(copy.path("state")))
                            && !ReviewOnWork.isTrue(copy.path("closedAsFixed"))
                            && !"RESOLVED".equals(Js.string(copy.path("threadState"))))) targets.add(id);
        }
        return targets;
    }

    /** The public Not met results that the handoff offers, in its order: what a quiet review on the work rests on. */
    static List<UUID> publicBasis(WorkPlaceHandoff handoff) {
        return handoff.results().stream()
                .filter(ReviewOnWork::publicNotMet)
                .map(result -> UUID.fromString(Evidence.text(result.path("resultId"))))
                .toList();
    }

    /** Whether the developer answered every problem that the handoff's public Not met results raise. */
    static boolean allAnswered(WorkPlaceHandoff handoff, Set<UUID> answered) {
        return AdmittedResults.withoutAnswered(handoff.results(), answered).stream()
                .noneMatch(ReviewOnWork::publicNotMet);
    }

    /**
     * Checks a {@code check_package} draft: its decisions and support against the session's admitted facts, then the
     * text policy of every piece, with links supplied only by the handoff's own quotes, and numbers by these quotes and
     * by the results that the piece rests on. Nothing is stored.
     */
    static Check check(Session session, JsonNode arguments) {
        if (arguments.has("editOf")) {
            var target = arguments.path("editOf");
            if (!target.isString() || !session.editTargets().contains(target.asString()))
                return new Check(null, List.of("Only a listed copy on this work can be corrected."));
        }
        var turn = session.turn();
        var read = ReviewOnWork.read(arguments, turn.restable(), turn.lineNotes(), turn.witnesses());
        var review = read.review();
        if (review == null) return new Check(null, read.errors());
        var refusal = FeedbackTextPolicy.suppliedBy(session.quotes()).refusal(texts(review, turn.restable()));
        if (refusal != null) return new Check(null, List.of(refusal.correction()));
        return new Check(review, List.of());
    }

    /** The review's texts by field, each with the words of the results that it rests on. */
    static Map<String, FeedbackTextPolicy.ComposedText> texts(
            ReviewOnWork.ComposedReview review, Map<String, Evidence.Result> results) {
        var texts = new LinkedHashMap<String, FeedbackTextPolicy.ComposedText>();
        var summary = review.summary();
        if (summary != null) texts.put("summary", text(summary.body(), summary.basedOn(), results));
        for (int index = 0; index < review.inline().size(); index++) {
            var note = review.inline().get(index);
            texts.put("notes[" + index + "]", text(note.body(), note.basedOn(), results));
        }
        return texts;
    }

    static FeedbackTextPolicy.ComposedText text(
            String body, List<Evidence.Ref> basedOn, Map<String, Evidence.Result> results) {
        return new FeedbackTextPolicy.ComposedText(
                body,
                basedOn.stream()
                        .map(Evidence.Ref::resultId)
                        .distinct()
                        .map(results::get)
                        .filter(Objects::nonNull)
                        .flatMap(result -> result.observations().stream())
                        .toList());
    }

    /** What a checked draft repeats of its own notes and of the notes that may still stand on the work, a line for each. */
    static List<String> repeats(Session session, ReviewOnWork.ComposedReview review) {
        var turn = session.turn();
        return ReviewOnWork.repeats(review, turn.earlierNotes(), turn.restable()).stream()
                .map(repeat -> {
                    String problems = repeat.entry() + " cites " + String.join(", ", repeat.problemIds()) + ", ";
                    String quote = repeat.quote() == null ? "" : " (\"" + repeat.quote() + "\")";
                    return repeat.alreadyCitedBy() == null
                            ? problems + "which an earlier note on this work raised" + quote
                                    + ". Drop the entry, or keep it only when it says what the earlier note does not."
                            : problems + "which " + repeat.alreadyCitedBy() + " already cites" + quote
                                    + ". Merge the two, drop one, or keep both when each says something the other does"
                                    + " not.";
                })
                .toList();
    }

    /**
     * A refused answer. One that edits an earlier comment is not asked for again: the next answer could leave
     * {@code editOf} out, and a refused correction never posts a new comment.
     */
    static WorkPlaceCompositions.Check.Refused refused(JsonNode arguments, CheckRefusal reason, List<String> errors) {
        return new WorkPlaceCompositions.Check.Refused(
                reason, errors, reason.isOfTheAnswer() && !arguments.has("editOf"));
    }
}
