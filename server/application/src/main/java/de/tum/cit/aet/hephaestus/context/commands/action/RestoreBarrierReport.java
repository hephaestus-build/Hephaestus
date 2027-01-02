package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * What an instance admin sees of the restore barrier: its state, the count of each outcome, and the sends that it
 * marked. A send shows its kind, operation, outcome, reason code and workspace slug, never its payload, recipient or keys.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("The barrier holds the sends of the whole instance")
public class RestoreBarrierReport {

    public static final int PAGE = 200;

    private final RestoreBarrierRepository barrier;
    private final ActionKinds registry;
    private final Workspaces workspaces;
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

    /** One send that the barrier marked. A personal workspace shows no slug: its slug can name its person. */
    public record RestoreSendDTO(
            @NonNull UUID id,

            @Schema(
                    description =
                            "The name of the kind of send, as its integration declares it. A release can add a name: show an unknown one as it is.")
            @NonNull
            String kind,

            @Schema(description = "What a send of the kind WORK_COMMENT does. The other kinds have none.") @Nullable
            FeedbackSendAction operation,

            @NonNull Outcome outcome,

            @Schema(
                    description =
                            "Why the check ended, such as checks-stopped. Free text: show it, do not match on it.")
            @Nullable
            String reason,

            @NonNull Instant createdAt,
            @Nullable String workspaceSlug) {}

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

            @NonNull List<RestoreOutcomeCountDTO> counts,

            @Schema(description = "The counts when the barrier lifted") @Nullable
            List<RestoreOutcomeCountDTO> liftCounts,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Some sends that the barrier counted at its lift are no longer listed")
            boolean someNotListed,

            @NonNull CursorPageDTO<RestoreSendDTO> sends) {}

    @Transactional(readOnly = true)
    public RestoreBarrierDTO read(long actor, @Nullable String cursor, int size) {
        var row = barrier.findBarrier().orElse(null);
        @Nullable Instant heldSince = row == null ? null : row.getHeldSince();
        if (row == null || heldSince == null)
            return new RestoreBarrierDTO(State.NONE, null, null, 0, 0, List.of(), null, false, CursorPageDTO.empty());
        Map<Outcome, Long> current = new EnumMap<>(Outcome.class);
        for (var count : barrier.countMarked(heldSince, registry.names()))
            current.put(Outcome.valueOf(count.getOutcome()), count.getSends());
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
                sends(heldSince, TimeUuidCursor.decode(cursor), size));
    }

    /**
     * A check after the lift moves a send out of PENDING only, so a lower count means sends that this list cannot show:
     * deleted ones, or ones of a kind that this build does not know, which the lift counted.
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

    private CursorPageDTO<RestoreSendDTO> sends(Instant heldSince, @Nullable TimeUuidCursor after, int size) {
        var rows = barrier.findMarked(
                heldSince,
                registry.names(),
                after == null ? null : after.at(),
                after == null ? null : after.id(),
                size + 1);
        var page = rows.subList(0, Math.min(size, rows.size()));
        var slugs = workspaces.findAll(page.stream()
                .map(RestoreBarrierRepository.MarkedRow::getWorkspaceId)
                .filter(Objects::nonNull)
                .toList());
        var content = page.stream()
                .map(send -> {
                    Long workspace = send.getWorkspaceId();
                    var summary = workspace == null ? null : slugs.get(workspace);
                    String operation = send.getOperation();
                    return new RestoreSendDTO(
                            send.getId(),
                            send.getKind(),
                            operation == null ? null : FeedbackSendAction.valueOf(operation),
                            Outcome.valueOf(send.getOutcome()),
                            send.getReason(),
                            send.getCreatedAt(),
                            summary == null || summary.personal() ? null : summary.slug());
                })
                .toList();
        var last = page.isEmpty() ? null : page.getLast();
        return new CursorPageDTO<>(
                content,
                rows.size() > size && last != null
                        ? new TimeUuidCursor(last.getCreatedAt(), last.getId()).encode()
                        : null);
    }
}
