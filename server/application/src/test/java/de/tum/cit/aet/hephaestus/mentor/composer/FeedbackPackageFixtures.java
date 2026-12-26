package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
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
                null,
                null,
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
        return closePrivate(FeedbackDestination.CONVERSATION, resultIds, answered, cause, false)
                .packages();
    }

    public record PrivateClose(@Nullable CompositionStop handedOn, List<FeedbackPackage> packages) {}

    public static PrivateClose closePrivate(
            FeedbackDestination destination,
            List<UUID> resultIds,
            Set<UUID> answered,
            @Nullable CompositionStop cause,
            boolean lastAttempt)
            throws IOException {
        var server = privateServer(destination, resultIds, answered, lastAttempt);
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        var handedOn =
                server.closing().close(server.job, identity, cause == null ? Map.of() : Map.of(destination, cause));
        return new PrivateClose(handedOn, List.copyOf(server.accepted));
    }

    static ComposerReplay.Server privateServer(
            FeedbackDestination destination, List<UUID> resultIds, Set<UUID> answered, boolean lastAttempt)
            throws IOException {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var basis = ComposerReplay.basis(replay);
        var input = (ObjectNode) basis.admission();
        var page = input.withObject("/practicePageSupport");
        var conversation = input.withObject("/conversationEligibility");
        if (destination == FeedbackDestination.PRACTICE_PAGE) {
            var practices = page.withArray("practices");
            var supported = (ObjectNode) practices.get(0);
            for (int i = 1; i < resultIds.size(); i++)
                practices.set(
                        i,
                        supported
                                .deepCopy()
                                .put(
                                        "practiceSlug",
                                        practices.get(i).path("practiceSlug").asString()));
        } else {
            page.put("state", "REFUSED");
        }
        var admitted = input.withArray("admitted");
        var routes = conversation.withArray("results");
        for (int i = 0; i < resultIds.size(); i++) {
            ((ObjectNode) admitted.get(i)).put("resultId", resultIds.get(i).toString());
            ((ObjectNode) routes.get(i)).put("resultId", resultIds.get(i).toString());
        }
        if (destination == FeedbackDestination.PRACTICE_PAGE) {
            conversation.put("state", "REFUSED");
            routes.removeAll();
        }
        var server = new ComposerReplay.Server(basis);
        if (lastAttempt) RuntimeJobTestData.spent(server.job, server.capacity.reviewRetries());
        var read = server.compositionAdmissions.compositionAdmission(server.job);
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
                                            .toList()),
                            null));
        }
        return server;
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
                null,
                null,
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
