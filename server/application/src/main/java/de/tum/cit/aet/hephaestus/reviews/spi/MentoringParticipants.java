package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public interface MentoringParticipants {
    long knownParticipants(long workspaceId, Instant start, Instant end);

    List<Active> activeMentoring(long workspaceId);

    @Schema(name = "ActiveMentoringDTO")
    record Active(
            @NonNull String operation,
            @NonNull String state,
            @NonNull Instant since,
            @Nullable String hold,
            @NonNull Integer attempt,
            @Nullable String models,
            @Nullable Long tokens,
            @Nullable String participant,
            @Nullable BigDecimal cost) {}
}
