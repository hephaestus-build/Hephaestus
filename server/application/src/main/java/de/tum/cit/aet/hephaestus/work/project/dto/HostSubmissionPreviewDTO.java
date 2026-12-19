package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Preview;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionDraftDTO.HostSubmissionNoteDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.net.URI;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a submission of the draft would store, read by the same indexer; a preview stores nothing. */
public record HostSubmissionPreviewDTO(
        @Nullable String title,
        @Nullable HostSubmissionNoteDTO note,
        @Nullable URI liveLink,
        @NonNull List<HostSubmissionElementDTO> elements,
        @NonNull List<HostSubmissionLimitationDTO> limitations) {

    public static HostSubmissionPreviewDTO from(Preview preview) {
        var note = preview.note();
        return new HostSubmissionPreviewDTO(
                preview.title(),
                note == null ? null : new HostSubmissionNoteDTO(note.text(), note.sharedWithReview()),
                preview.liveLink(),
                preview.elements().stream()
                        .map(element -> new HostSubmissionElementDTO(
                                element.id(), element.kind(), element.label(), element.parentId(), element.text()))
                        .toList(),
                preview.limitations().stream()
                        .map(limit -> new HostSubmissionLimitationDTO(limit.code(), limit.count()))
                        .toList());
    }

    public record HostSubmissionElementDTO(
            @NonNull String id,
            @NonNull String kind,
            @NonNull String label,
            @Nullable String parentId,
            @NonNull List<String> text) {}

    public record HostSubmissionLimitationDTO(
            @NonNull String code,
            @Schema(requiredMode = RequiredMode.REQUIRED) int count) {}
}
