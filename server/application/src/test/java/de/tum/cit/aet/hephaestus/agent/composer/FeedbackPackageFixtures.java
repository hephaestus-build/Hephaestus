package de.tum.cit.aet.hephaestus.agent.composer;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Builds packages by the same calls the composer and closing use. */
public final class FeedbackPackageFixtures {
    private FeedbackPackageFixtures() {}

    public static FeedbackPackage nothingNew(FeedbackDestination destination, UUID result) {
        return CompositionPackages.withheld(destination, FeedbackStopReason.NOTHING_NEW, List.of(result));
    }

    public static FeedbackPackage quietBatch(FeedbackDestination destination, List<UUID> results) {
        return new FeedbackPackage(
                results,
                results.stream()
                        .map(result -> quiet(destination, result).composition().getFirst())
                        .toList(),
                false,
                null);
    }

    public static FeedbackPackage withPending(FeedbackDestination destination, UUID authored, List<UUID> pending) {
        return CompositionPackages.withPrivateWithholdings(
                quiet(destination, authored),
                destination,
                pending.stream().map(List::of).toList());
    }

    /** Drives actual closing with the replay's eligible routes and the caller's two sealed result IDs. */
    public static List<FeedbackPackage> closeConversation(
            List<UUID> resultIds, Set<UUID> answered, @Nullable CompositionStop cause) throws IOException {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var basis = ComposerReplay.basis(replay);
        var input = (ObjectNode) basis.admission();
        input.withObject("/practicePageSupport").put("state", "REFUSED");
        var admitted = input.withArray("admitted");
        var routes = input.withObject("/conversationEligibility").withArray("results");
        for (int i = 0; i < resultIds.size(); i++) {
            ((ObjectNode) admitted.get(i)).put("resultId", resultIds.get(i).toString());
            ((ObjectNode) routes.get(i)).put("resultId", resultIds.get(i).toString());
        }
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var destination = FeedbackDestination.CONVERSATION;
        if (!answered.isEmpty()) {
            var problems = read.response().admitted().stream()
                    .filter(result -> answered.contains(result.resultId()))
                    .flatMap(result -> result.problems().stream())
                    .map(problem -> problem.id())
                    .collect(Collectors.toSet());
            when(server.compositionAdmissions.compositionAdmission(server.job))
                    .thenReturn(new CompositionAdmissions.CompositionAdmission(
                            read.response(),
                            problems,
                            Map.of(
                                    destination,
                                    resultIds.stream()
                                            .filter(answered::contains)
                                            .toList())));
        }
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        server.closing().close(server.job, identity, cause == null ? Map.of() : Map.of(destination, cause));
        return server.accepted.stream()
                .filter(batch -> batch.composition().getFirst().destination() == destination)
                .toList();
    }

    public static FeedbackPackage pageCard(UUID result) {
        var piece = new PrivateFeedback.Piece(
                FeedbackDestination.PRACTICE_PAGE.name(),
                "focused-tests",
                "NEW",
                List.of(new Evidence.Ref(result.toString(), null)),
                null,
                null,
                List.of(),
                "Check error paths",
                "Keep the cause when an operation fails.",
                "Add a focused regression test.",
                null);
        return CompositionPackages.piece(piece, List.of(), result.toString());
    }

    public static FeedbackPackage mixedPrivateBatch(
            FeedbackDestination destination, UUID result, UUID sibling, boolean answered) {
        var authored = quiet(destination, sibling);
        if (answered) {
            var state = mixedPrivate(result, "answered", sibling, UUID.randomUUID());
            return CompositionPackages.withPrivateWithholdings(
                    authored, destination, state.nothingNew().getOrDefault(destination, List.of()));
        }
        return new FeedbackPackage(
                List.of(sibling, result),
                List.of(
                        authored.composition().getFirst(),
                        quiet(destination, result).composition().getFirst()),
                false,
                null);
    }

    static Admission mixedPrivate(UUID result, String slug, UUID sibling, UUID problem) {
        var response = new JsonMapper().readTree("""
            {
              "admitted": [
                {"resultId":"%1$s","practiceSlug":"%2$s","outcome":"NOT_MET","problems":[{"id":"%4$s"}]},
                {"resultId":"%3$s","practiceSlug":"offered","outcome":"NOT_MET","problems":[{"id":"%5$s"}]}
              ],
              "practicePageSupport": {"state":"COMPLETE","readAt":"2026-10-14T00:00:00Z","practices":[
                {"practiceSlug":"%2$s","decision":"RECENTLY_SURFACED","occurrences":[]},
                {"practiceSlug":"offered","decision":"ADMIT","occurrences":[]}
              ]},
              "conversationEligibility": {"state":"COMPLETE","readAt":"2026-10-14T00:00:00Z","results":[
                {"resultId":"%1$s","decision":"GATE_REFUSED","stopReason":"NOTHING_NEW"},
                {"resultId":"%3$s","decision":"ADMIT"}
              ]}
            }
            """.formatted(result, slug, sibling, problem, UUID.randomUUID()));
        return Admission.of(response, Map.of())
                .forComposition(
                        Set.of(problem),
                        Map.of(
                                FeedbackDestination.PRACTICE_PAGE, List.of(result),
                                FeedbackDestination.CONVERSATION, List.of(result)));
    }

    public static FeedbackPackage quiet(FeedbackDestination destination, UUID result) {
        var support = List.of(new Evidence.Ref(result.toString(), null));
        if (destination == FeedbackDestination.ON_WORK)
            return CompositionPackages.review(
                    new ReviewOnWork.ComposedReview(
                            null, List.of(), List.of(new ReviewOnWork.Withheld(support, "BELOW_BAR", List.of()))),
                    null);
        var piece = new PrivateFeedback.Piece(
                destination.name(),
                "focused-tests",
                "WITHHOLD",
                support,
                null,
                "BELOW_BAR",
                List.of(),
                null,
                null,
                null,
                null);
        return CompositionPackages.piece(piece, List.of(), result.toString());
    }

    public static FeedbackPackage raised(UUID result) {
        var support = List.of(new Evidence.Ref(result.toString(), null));
        return CompositionPackages.review(
                new ReviewOnWork.ComposedReview(
                        new ReviewOnWork.Summary("Add a focused regression test.", support), List.of(), List.of()),
                null);
    }
}
