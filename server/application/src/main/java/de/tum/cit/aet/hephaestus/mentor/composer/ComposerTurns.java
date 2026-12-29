package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What a composition's sessions render, as pure functions of the retained inputs: the files its turns read, the first
 * turn of a private destination, the legacy review on the work's turn ({@link OnWorkTurn} renders it), and the prepared
 * review on the work that private feedback follows.
 */
final class ComposerTurns {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    /** Reads the retained files, which are plain JSON: no application module changes how they parse. */
    private static final JsonMapper MAPPER = new JsonMapper();

    private ComposerTurns() {}

    /** The files a composition renders its turns from: the retained inputs, the request and the page support. */
    static ComposerFiles workspace(Map<String, byte[]> inputs, byte[] requestBytes, Admission state) {
        var files = new ComposerFiles(inputs);
        files.put(SandboxLayout.FEEDBACK_COMPOSITION_PATH, requestBytes);
        if (state.complete("PRACTICE_PAGE") && state.practicePageSupport() != null)
            files.put(ComposerFiles.SUPPORT, utf8(JsonText.stringify(state.shown(state.practicePageSupport()), 2)));
        return files;
    }

    static List<String> practiceSlugs(JsonNode practiceIndex) {
        var slugs = new TreeSet<String>();
        Js.listOf(practiceIndex).forEach(practice -> slugs.add(Evidence.text(practice.path("slug"))));
        return List.copyOf(slugs);
    }

    /** The practices the review took on that have no result in {@code settled}, so nothing is said about them. */
    static List<String> notReached(JsonNode practiceIndex, Set<String> settled) {
        return Js.listOf(practiceIndex).stream()
                .map(practice -> Evidence.text(practice.path("slug")))
                .filter(slug -> !settled.contains(slug))
                .toList();
    }

    /**
     * The legacy review on the work: its turn from the admission's results and the request's copy forms. A practice whose
     * only result is private is "not reached" here, so the turn does not show that such a result exists.
     */
    static ReviewCompositionTurn reviewTurn(
            ComposerFiles files,
            CapturedWork captured,
            JsonNode folderIndex,
            JsonNode practiceIndex,
            Admission state,
            PrivateFeedback.Request request,
            JsonNode read,
            PrimarySource.Reader reader) {
        return OnWorkTurn.render(
                files,
                captured,
                folderIndex,
                practiceIndex,
                state.results(),
                request.onWorkCopyForms,
                read,
                notReached(practiceIndex, state.publicPractices()),
                reader);
    }

    /** The private turn includes proven primary source for its routed concerns, as the public turn does. */
    static String privateTurn(
            ComposerFiles files,
            CapturedWork captured,
            PrivateFeedback.Request request,
            Admission state,
            ReviewOnWork.@Nullable ComposedReview review,
            Map<String, List<String>> routes,
            List<String> notReached) {
        String brief = captured.brief();
        JsonNode folderIndex = files.json(SandboxLayout.MANIFEST_PATH, MAPPER).orElse(JSON.missingNode());
        var composable = PrivateFeedback.composable(state, routes);
        var eligible = state.results().stream()
                .filter(result -> {
                    String slug = result.path("practiceSlug").asString();
                    return composable.contains(slug)
                            && request.openPrivate().stream()
                                    .anyMatch(destination ->
                                            routes.getOrDefault(slug, List.of()).contains(destination));
                })
                .toList();
        String primary = PrimarySource.reference(
                files,
                ComposerFiles.CONTEXT_ROOT,
                ComposerFiles.REPOSITORY_ROOT,
                folderIndex,
                new ArrayList<>(eligible),
                PrimarySource.captured(files, folderIndex, ComposerFiles.CONTEXT_ROOT, ComposerFiles.REPOSITORY_ROOT));
        return String.join(
                "\n\n",
                List.of(brief, primary, PrivateFeedback.turn(files, MAPPER, request, state, review, routes, notReached))
                        .stream()
                        .filter(part -> !part.isEmpty())
                        .toList());
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** A private turn may follow a public piece only if every reference belongs to its person. */
    static Optional<CompositionAdmissions.PreparedReview> ownReview(
            CompositionAdmissions.PreparedReview review, Admission state) {
        var ids = state.results().stream()
                .map(row -> row.path("resultId").asString())
                .collect(Collectors.toSet());
        Predicate<List<FeedbackCompositionTrace.Support>> own = refs -> !refs.isEmpty()
                && refs.stream().allMatch(ref -> ids.contains(ref.resultId().toString()));
        var summary = own.test(review.summaryBasis()) ? review.summary() : null;
        var notes =
                review.notes().stream().filter(note -> own.test(note.basedOn())).toList();
        var quiet = review.withheld().stream()
                .filter(piece -> own.test(piece.basedOn()))
                .toList();
        if (summary == null && notes.isEmpty() && quiet.isEmpty()) return Optional.empty();
        return Optional.of(new CompositionAdmissions.PreparedReview(
                review.id(), summary, summary == null ? List.of() : review.summaryBasis(), notes, quiet));
    }

    /** A review on the work that an attempt prepared, as a composition holds one it composed. */
    static ReviewOnWork.ComposedReview review(CompositionAdmissions.PreparedReview prepared) {
        String summary = prepared.summary();
        return new ReviewOnWork.ComposedReview(
                summary == null ? null : new ReviewOnWork.Summary(summary, evidence(prepared.summaryBasis())),
                prepared.notes().stream()
                        .map(note -> new ReviewOnWork.InlineNote(
                                note.body(),
                                evidence(note.basedOn()),
                                new ReviewOnWork.Anchor(
                                        note.anchor().problemId().toString(),
                                        note.anchor().citationIndex())))
                        .toList(),
                prepared.withheld().stream()
                        .map(decision -> new ReviewOnWork.Withheld(
                                evidence(decision.basedOn()), decision.reason(), decision.witnessIds()))
                        .toList());
    }

    private static List<Evidence.Ref> evidence(List<FeedbackCompositionTrace.Support> support) {
        return support.stream()
                .map(ref -> new Evidence.Ref(
                        ref.resultId().toString(),
                        ref.problemId() == null ? null : ref.problemId().toString()))
                .toList();
    }
}
