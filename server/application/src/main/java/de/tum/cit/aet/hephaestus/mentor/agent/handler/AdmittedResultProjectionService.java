package de.tum.cit.aet.hephaestus.mentor.agent.handler;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.mentor.agent.handler.composition.PinnedInlineAnchorQuery;
import de.tum.cit.aet.hephaestus.mentor.agent.handler.composition.PinnedInlineAnchors;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.PublicReviewEligibility;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto.AdmittedProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto.AdmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto.ProjectedCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProblemIdentityQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SearchWarrant;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Projects admitted evidence and its independently checked feedback placement. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AdmittedResultProjectionService {
    private final ReviewJobAssignments assignments;
    private final PublicReviewEligibility publicEligibility;
    private final PinnedInlineAnchorQuery inlineAnchors;
    private final ProblemIdentityQuery problemIdentities;
    private final ObjectMapper mapper;

    /** The problems that the legacy plan and the work place leave out: answered before {@code asOf}. */
    public Set<UUID> answeredProblems(ReviewJob job, List<AdmittedResultSnapshot> admitted, Instant asOf) {
        return publicEligibility.answeredProblems(job, admitted, asOf);
    }

    public List<AdmittedResultDTO> results(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        var pinned = assignments.load(job).stream()
                .collect(Collectors.toMap(a -> a.practice().practiceId(), Function.identity()));
        Set<UUID> eligible = publicEligibility.publicResultIds(job, admitted);
        var placement = inlineAnchors.placement(job);
        Map<UUID, String> identities = problemIdentities.identities(
                job.getWorkspaceId(),
                admitted.stream()
                        .flatMap(row -> row.problems().stream())
                        .map(AdmittedProblemSnapshot::id)
                        .toList());
        return admitted.stream()
                .map(row -> {
                    var candidate = row.candidate();
                    var assignment = Objects.requireNonNull(pinned.get(candidate.practiceId()));
                    boolean summaryOnly = !assignment.practice().definition().lineNotes();
                    boolean publicEligible = eligible.contains(row.id());
                    var problems = row.problems().stream()
                            .map(problem -> {
                                var child = problem.candidate();
                                return new AdmittedProblemDTO(
                                        problem.id(),
                                        child.severity(),
                                        child.summary(),
                                        row.id(),
                                        child.position(),
                                        child.key(),
                                        child.explanation(),
                                        projected(child.citations(), !summaryOnly ? placement : null),
                                        child.basis(),
                                        child.nextStep(),
                                        publicEligible,
                                        identities.get(problem.id()));
                            })
                            .toList();
                    JsonNode evidence = mapper.valueToTree(new ProjectedEvidence(
                            projected(candidate.evidence().citations(), null),
                                    candidate.evidence().search(),
                            candidate.evidence().inapplicability(),
                                    candidate.evidence().openQuestions().stream()
                                            .map(question -> new ProjectedQuestion(
                                                    question.openQuestion(),
                                                    question.wouldSettleIt(),
                                                    question.citation() == null
                                                            ? null
                                                            : projected(List.of(question.citation()), null)
                                                                    .getFirst()))
                                            .toList()));
                    var sourceExample = candidate.example();
                    JsonNode example = sourceExample == null
                            ? null
                            : mapper.valueToTree(new ProjectedExample(
                                    projected(List.of(sourceExample.citation()), null)
                                            .getFirst(),
                                    sourceExample.note()));
                    return new AdmittedResultDTO(
                            assignment.practiceSlug(),
                            Long.toString(candidate.itemId()),
                            row.id(),
                            candidate.outcome(),
                            candidate.summary(),
                            candidate.explanation(),
                            evidence,
                            example,
                            candidate.coverage(),
                            problems,
                            summaryOnly,
                            publicEligible);
                })
                .toList();
    }

    /** See {@link PublicReviewEligibility#unlinkedAuthorResultIds}. */
    public Set<UUID> unlinkedAuthorResultIds(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        return publicEligibility.unlinkedAuthorResultIds(job, admitted);
    }

    /** See {@link PublicReviewEligibility#placeWithheldResultIds}. */
    public Set<UUID> placeWithheldResultIds(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        return publicEligibility.placeWithheldResultIds(job, admitted);
    }

    public Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors(ReviewJob job, List<AdmittedResultSnapshot> rows) {
        return anchors(rows, inlineAnchors.placement(job));
    }

    /**
     * The anchors that a copied change file permits, such as the one a work-place handoff carries: the job removes its
     * own composition inputs when its attempt ends, before the mentor checks an answer.
     */
    public Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors(
            List<AdmittedResultSnapshot> rows, byte @Nullable [] change) {
        return anchors(rows, inlineAnchors.placement(change));
    }

    /** The anchors of the rows' problems that {@code placement} permits; none when nothing pins the placement. */
    private Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors(
            List<AdmittedResultSnapshot> rows, @Nullable PinnedInlineAnchors placement) {
        var anchors = new LinkedHashMap<ComposedFeedback.Anchor, FeedbackAnchor>();
        for (var row : rows)
            for (var problem : row.problems()) {
                var citations = projected(problem.candidate().citations(), placement);
                citations.stream()
                        .filter(ProjectedCitationDTO::anchorable)
                        .forEach(citation -> anchors.put(
                                new ComposedFeedback.Anchor(problem.id(), citation.index()),
                                new FeedbackAnchor(
                                        Objects.requireNonNull(citation.path()),
                                        citation.startLine(),
                                        citation.endLine(),
                                        Objects.requireNonNull(placement)
                                                .placementSide(problem.candidate()
                                                        .citations()
                                                        .get(citation.index())))));
            }
        return Map.copyOf(anchors);
    }

    private List<ProjectedCitationDTO> projected(
            List<EvidenceCitation> citations, @Nullable PinnedInlineAnchors placement) {
        var projected = new ArrayList<ProjectedCitationDTO>();
        for (int index = 0; index < citations.size(); index++) {
            var citation = citations.get(index);
            boolean anchorable = placement != null && placement.permits(citation);
            projected.add(new ProjectedCitationDTO(
                    citation.sourceKind().value(),
                    citation.sourcePath(),
                    citation.path(),
                    citation.side(),
                    citation.commit(),
                    citation.startLine(),
                    citation.endLine(),
                    citation.quote(),
                    citation.verification(),
                    index,
                    anchorable));
        }
        return List.copyOf(projected);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record ProjectedEvidence(
            List<ProjectedCitationDTO> citations,
            @Nullable SearchWarrant search,
            @Nullable InapplicabilityWarrant inapplicability,
            List<ProjectedQuestion> openQuestions) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record ProjectedQuestion(
            String openQuestion,
            String wouldSettleIt,
            @Nullable ProjectedCitationDTO citation) {}

    private record ProjectedExample(ProjectedCitationDTO citation, String note) {}
}
