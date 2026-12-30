package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetail;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Entry;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record SourceActivityDTO(
        @NonNull String itemId,
        @NonNull Visible reference,
        @Nullable Visible author,
        @NonNull List<SourceOccurrenceDTO> occurrences,
        @NonNull List<SourceActionDTO> actions,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int omitted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasLinkedWork,
        @Nullable ActivityOutcomeDTO outcome,
        @Nullable ActivityWorkDTO scm,
        @Nullable Integer replyCount,
        @Nullable List<Visible> participants,
        @Nullable Visible lastEditor,
        @Nullable Integer stickyCount,
        @Nullable CheckState pipelineStatus,
        @Nullable Integer approvalCount,
        @Nullable List<LabelInfoDTO> labels) {
    private static final int HISTORY = 20;

    public static SourceActivityDTO from(
            String itemId,
            Visible reference,
            Entry entry,
            boolean linked,
            @Nullable ActivityOutcomeDTO outcome,
            @Nullable ActivityWorkDTO scm,
            ScmWorkDetail.@Nullable Summary details) {
        var events = entry.occurrences().stream()
                .limit(HISTORY)
                .map(event -> new SourceOccurrenceDTO(
                        event.kind(),
                        event.occurredAt(),
                        person(reference, event.actor()),
                        null,
                        null,
                        null,
                        null,
                        null,
                        event.url()))
                .toList();
        var actions = entry.counts().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(count -> new SourceActionDTO(count.getKey(), count.getValue()))
                .toList();
        int total = actions.stream().mapToInt(SourceActionDTO::count).sum();
        var facts = entry.facts();
        var participants = facts == null ? null : facts.participants();
        if (participants != null && participants.stream().anyMatch(value -> person(reference, value) == null))
            participants = null;
        return new SourceActivityDTO(
                itemId,
                reference.withItemId(itemId),
                person(reference, entry.author()),
                events,
                actions,
                total - events.size(),
                scm == null ? linked : scm.hasLinkedWork(),
                outcome,
                scm == null
                        ? null
                        : new ActivityWorkDTO(
                                scm.id(),
                                scm.work(),
                                scm.actions(),
                                scm.lastOccurredAt(),
                                scm.people(),
                                scm.occurrences(),
                                scm.itemId(),
                                scm.hasLinkedWork(),
                                outcome),
                facts == null ? null : facts.replyCount(),
                participants,
                facts == null ? null : person(reference, facts.lastEditor()),
                facts == null ? null : facts.stickyCount(),
                scm == null || scm.work() == null ? null : scm.work().checks(),
                details == null ? null : details.approvalCount(),
                details == null ? null : details.labels());
    }

    private static @Nullable Visible person(Visible reference, @Nullable Visible value) {
        return value != null
                        && value.origin().equals(reference.origin())
                        && "person".equals(value.kind())
                        && "AVAILABLE".equals(value.availability())
                ? value
                : null;
    }

    public record SourceActionDTO(
            @NonNull String kind,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int count) {}
}
