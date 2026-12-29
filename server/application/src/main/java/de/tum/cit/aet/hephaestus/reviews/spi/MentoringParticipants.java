package de.tum.cit.aet.hephaestus.reviews.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface MentoringParticipants {
    long knownParticipants(long workspaceId, Instant start, Instant end);

    List<Active> activeMentoring(long workspaceId);

    Page<MentoringRunDTO> mentoringRuns(
            long workspaceId,
            Instant start,
            Instant end,
            MentoringRunDTO.@Nullable Source source,
            MentoringRunDTO.@Nullable Status status,
            Pageable page);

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
