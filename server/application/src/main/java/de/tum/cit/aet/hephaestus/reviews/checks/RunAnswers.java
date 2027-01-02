package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a run answered about one item, before admission.
 *
 * @param digests the digest of each place that the run read to its end
 */
@NamedInterface(name = "admission", propagate = false)
public record RunAnswers(List<Coverage> coverage, List<Answer> answers, List<Claim> claims, Map<Spot, String> digests) {
    public RunAnswers {
        coverage = List.copyOf(coverage);
        answers = List.copyOf(answers);
        claims = List.copyOf(claims);
        digests = Map.copyOf(digests);
    }

    /** One comment, commit or file of the item. Both are absent for the item itself. */
    public record Place(@Nullable String partType, @Nullable String partKey) {
        public static final Place ITEM = new Place(null, null);

        /** Where the text of this place is, or null for the item itself, which has no text of its own. */
        @Nullable
        Spot spot(long item) {
            return partType == null ? null : new Spot(item, partType, partKey);
        }
    }

    /** The sentence of an item that an answer is measured against. Its key is the digest of its words. */
    public record Requirement(String key, Proof said) {
        public long item() {
            return said.itemId();
        }
    }

    /**
     * @param places every subject of the criterion, when {@code complete}
     * @param left each subject that got no answer
     */
    public record Coverage(
            long criterionId, long criterionVersionId, boolean complete, List<Place> places, List<Left> left) {
        public Coverage {
            places = List.copyOf(places);
            left = List.copyOf(left);
        }
    }

    public record Left(Place place, Gap reason) {}

    /** Why a subject has no answer. The exact technical reason stays with the step of the run. */
    public enum Gap {
        NOT_SELECTED,
        TOO_LARGE,
        UNREADABLE,
        NO_ACCESS,
        LIMIT,
        FAILED,
        WITHHELD
    }

    /**
     * @param answerForm a guarded copy of the criterion's own
     * @param people the {@code provider_user} of each person whose work the answer is about
     * @param claims the number of each Finding that explains the answer
     */
    public record Answer(
            UUID id,
            long criterionId,
            long criterionVersionId,
            String answerForm,
            Place place,
            @Nullable Requirement requirement,
            String status,
            @Nullable String inconclusiveReason,
            @Nullable String optionKey,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable String explanation,
            Instant occurredAt,
            List<Long> people,
            List<Output> outputs,
            List<Proof> evidence,
            List<Integer> claims) {
        public Answer {
            people = List.copyOf(people);
            outputs = List.copyOf(outputs);
            evidence = List.copyOf(evidence);
            claims = List.copyOf(claims);
        }

        boolean says(Standing standing) {
            return status.equals(standing.status())
                    && Objects.equals(optionKey, standing.optionKey())
                    && same(value, standing.value())
                    && same(total, standing.total());
        }

        private static boolean same(@Nullable BigDecimal one, @Nullable BigDecimal other) {
            if (one == null || other == null) return one == null && other == null;
            return one.compareTo(other) == 0;
        }
    }

    /**
     * What one evaluator returned.
     *
     * @param name the rule or tool. For a model the name comes from the record of the call
     * @param call the call as the runtime names it
     */
    public record Output(
            String evaluator,
            @Nullable String name,
            @Nullable String version,
            @Nullable String call,
            String status,
            @Nullable String optionKey,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable Double appliesProbability,
            @Nullable Double confidence,
            @Nullable List<Double> probabilities) {}

    /**
     * One statement of the run, which admission gives to a Finding.
     *
     * @param known the earlier Finding that the run states again
     * @param@param basis the practices by whose right it is said, by their key
     * @param@param learning the learning entries that help to do better, by their key
     */
    public record Claim(
            int number,
            @Nullable UUID known,
            String kind,
            String state,
            String statement,
            @Nullable String severity,
            @Nullable String explanation,
            List<String> basis,
            List<String> learning,
            List<Proof> evidence) {
        public Claim {
            basis = List.copyOf(basis);
            learning = List.copyOf(learning);
            evidence = List.copyOf(evidence);
        }

        /** The place that it is about, or null when that is the whole item. */
        @Nullable
        public Proof about() {
            return evidence.stream().filter(Proof::subject).findFirst().orElse(null);
        }
    }

    /**
     * A Check in force.
     *
     * @param corrected whether a person gave the answer
     * @param cited each part that its evidence is from
     * @param digests the digest of each of them that was read to its end
     */
    record Standing(
            UUID id,
            long criterionId,
            Place place,
            @Nullable Long requirementItem,
            @Nullable String requirementKey,
            @Nullable String subjectDigest,
            String status,
            @Nullable String optionKey,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            Instant orderedAt,
            boolean corrected,
            Set<Spot> cited,
            Map<Spot, String> digests) {
        Standing {
            cited = Set.copyOf(cited);
            digests = Map.copyOf(digests);
        }

        /** Whether the text of its place, or of a part that its evidence is from, is now known to be another one. */
        boolean changed(Map<Spot, String> now, long item) {
            var own = place.spot(item);
            return (own != null && differs(subjectDigest, now.get(own)))
                    || digests.entrySet().stream().anyMatch(one -> differs(one.getValue(), now.get(one.getKey())));
        }
    }

    /** Without a digest on both sides nobody can tell, so nothing changed. */
    public static boolean differs(@Nullable String before, @Nullable String now) {
        return before != null && now != null && !before.equals(now);
    }
}
