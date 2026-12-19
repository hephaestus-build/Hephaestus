package de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto;

import de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommand;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandKind;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A confirmed command, discriminated by its open-code {@code state}. */
@Schema(
        oneOf = {CardCommandDTO.Pending.class, CardCommandDTO.Done.class, CardCommandDTO.Refused.class},
        discriminatorProperty = "state",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "PENDING", schema = CardCommandDTO.Pending.class),
            @DiscriminatorMapping(value = "DONE", schema = CardCommandDTO.Done.class),
            @DiscriminatorMapping(value = "REFUSED", schema = CardCommandDTO.Refused.class)
        })
public sealed interface CardCommandDTO {
    String state();

    static CardCommandDTO of(CardCommand row) {
        var settledAt = row.getSettledAt();
        var reason = row.getReason();
        return switch (row.getState()) {
            case PENDING -> new Pending(row.getOperationId(), row.getCommand(), row.getConfirmedAt());
            case DONE ->
                new Done(
                        row.getOperationId(),
                        row.getCommand(),
                        row.getConfirmedAt(),
                        Objects.requireNonNull(settledAt));
            case REFUSED ->
                new Refused(
                        row.getOperationId(),
                        row.getCommand(),
                        row.getConfirmedAt(),
                        Objects.requireNonNull(settledAt),
                        Objects.requireNonNull(reason).code());
        };
    }

    @Schema(name = "PendingCardCommandDTO")
    record Pending(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "PENDING")
            String state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID operationId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            CardCommandKind command,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant confirmedAt)
            implements CardCommandDTO {
        public Pending(UUID operationId, CardCommandKind command, Instant confirmedAt) {
            this("PENDING", operationId, command, confirmedAt);
        }
    }

    @Schema(name = "DoneCardCommandDTO")
    record Done(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "DONE")
            String state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID operationId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            CardCommandKind command,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant confirmedAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant settledAt)
            implements CardCommandDTO {
        public Done(UUID operationId, CardCommandKind command, Instant confirmedAt, Instant settledAt) {
            this("DONE", operationId, command, confirmedAt, settledAt);
        }
    }

    /** {@code reason} is an open code; its label code is {@code card-command.refused.<reason>}. */
    @Schema(name = "RefusedCardCommandDTO")
    record Refused(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "REFUSED")
            String state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID operationId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            CardCommandKind command,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant confirmedAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant settledAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "An open code: attempt-limit, deadline, work-moved-on or restored")
            String reason)
            implements CardCommandDTO {
        public Refused(
                UUID operationId, CardCommandKind command, Instant confirmedAt, Instant settledAt, String reason) {
            this("REFUSED", operationId, command, confirmedAt, settledAt, reason);
        }
    }
}
