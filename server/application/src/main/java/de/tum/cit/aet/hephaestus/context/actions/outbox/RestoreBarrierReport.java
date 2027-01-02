package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * What an instance admin sees of the restore barrier: its state, and how many sends of each organization it marked, by
 * what they do and what their check found. It names no workspace, person or content: the hold belongs to the
 * installation, and its admin is no member of the other organizations.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("The barrier holds the sends of the whole instance")
public class RestoreBarrierReport {

    private final RestoreBarrierRepository barrier;
    private final RestoreCheckStore store;
    private final OrganizationJobs organizations;
    private final ObjectMapper mapper;

    @Schema(name = "RestoreBarrierState")
    public enum State {
        /** No restore raised the barrier on this database. */
        NONE,
        UP,
        LIFTED
    }

    /** The values of {@code agent_action.restore_outcome}. A check that proved nothing stays {@code PENDING}. */
    @Schema(name = "RestoreOutcome")
    public enum Outcome {
        PENDING,
        FOUND,
        LOCATED,
        ABSENT,
        REPEATS,
        SUPPRESSED,
        UNPROVEN,
        NOT_DECODED
    }

    public record RestoreOutcomeCountDTO(
            @NonNull Outcome outcome,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long sends) {}

    /** The sends of one organization that do the same and whose checks found the same. */
    public record RestoreHeldSendsDTO(
            @Schema(description = "The address of the organization") @NonNull
            String organization,

            @Schema(
                    description =
                            "The name of the kind of send, as its integration declares it. A release can add a name: show an unknown one as it is.")
            @NonNull
            String kind,

            @Schema(description = "What a send of the kind WORK_COMMENT does. The other kinds have none.") @Nullable
            FeedbackSendAction operation,

            @NonNull Outcome outcome,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long sends) {}

    public record RestoreBarrierDTO(
            @NonNull State state,

            @Schema(
                    implementation = String.class,
                    description = "When the barrier was raised, to the microsecond. It names the barrier: send it"
                            + " back as read. A date type that keeps milliseconds only changes it.")
            @Nullable
            Instant heldSince,

            @Schema(
                    implementation = String.class,
                    description = "When the barrier lifted, to the microsecond. Send it back as read.")
            @Nullable
            Instant liftedAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Security notices queued during this hold")
            long waitingSecurityEmails,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Listed emails that expired during the hold")
            long expiredEmails,

            @Schema(description = "The sends of the whole installation by outcome") @NonNull
            List<RestoreOutcomeCountDTO> counts,

            @Schema(description = "The counts when the barrier lifted") @Nullable
            List<RestoreOutcomeCountDTO> liftCounts,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Some sends that the barrier counted at its lift are no longer listed")
            boolean someNotListed,

            @Schema(description = "The same sends for each organization, also a suspended one") @NonNull
            List<RestoreHeldSendsDTO> organizations) {}

    /** Reads each organization in its own transaction, so a caller must hold none. */
    @Transactional(propagation = Propagation.NEVER)
    public RestoreBarrierDTO read(long actor) {
        var row = barrier.findBarrier().orElse(null);
        @Nullable Instant heldSince = row == null ? null : row.getHeldSince();
        if (row == null || heldSince == null)
            return new RestoreBarrierDTO(State.NONE, null, null, 0, 0, List.of(), null, false, List.of());
        Map<Outcome, Long> current = new EnumMap<>(Outcome.class);
        var held = organizations.inEveryOrganization(() -> held(heldSince)).stream()
                .flatMap(List::stream)
                .toList();
        for (var sends : held) current.merge(sends.outcome(), sends.sends(), Long::sum);
        @Nullable String liftJson = row.getLiftCounts();
        @Nullable Map<Outcome, Long> lifted = liftJson == null ? null : liftCounts(liftJson);
        var emails = barrier.emailCounts(actor, heldSince);
        return new RestoreBarrierDTO(
                row.getLiftedAt() == null ? State.UP : State.LIFTED,
                heldSince,
                row.getLiftedAt(),
                emails.getWaiting(),
                emails.getExpired(),
                counts(current),
                lifted == null ? null : counts(lifted),
                lifted != null && someNotListed(current, lifted),
                held);
    }

    /**
     * A check after the lift moves a send out of PENDING only, so a lower count means sends that were deleted since.
     */
    static boolean someNotListed(Map<Outcome, Long> current, Map<Outcome, Long> lifted) {
        return lifted.entrySet().stream()
                .anyMatch(entry -> current.getOrDefault(entry.getKey(), 0L) < entry.getValue());
    }

    private Map<Outcome, Long> liftCounts(String json) {
        Map<Outcome, Long> counts = new EnumMap<>(Outcome.class);
        mapper.readValue(json, new TypeReference<Map<String, Long>>() {})
                .forEach((outcome, sends) -> counts.put(Outcome.valueOf(outcome), sends));
        return counts;
    }

    private static List<RestoreOutcomeCountDTO> counts(Map<Outcome, Long> counts) {
        return counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .map(entry -> new RestoreOutcomeCountDTO(entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<RestoreHeldSendsDTO> held(Instant heldSince) {
        String organization = OrganizationJobs.requireCurrent().host();
        return store.countMarked(heldSince).stream()
                .map(count -> {
                    String operation = count.what().operation();
                    return new RestoreHeldSendsDTO(
                            organization,
                            count.what().kind(),
                            operation == null ? null : FeedbackSendAction.valueOf(operation),
                            Outcome.valueOf(count.what().outcome()),
                            count.sends());
                })
                .toList();
    }
}
