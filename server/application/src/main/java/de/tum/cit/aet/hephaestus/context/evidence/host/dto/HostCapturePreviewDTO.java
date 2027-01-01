package de.tum.cit.aet.hephaestus.context.evidence.host.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures.Preview;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a submission of the draft would store, read by the same indexer; a preview stores nothing. */
public record HostCapturePreviewDTO(
        @Nullable String title,
        @NonNull List<HostCaptureElementDTO> elements,
        @NonNull List<HostCaptureLimitationDTO> limitations) {

    public static HostCapturePreviewDTO from(Preview preview) {
        return new HostCapturePreviewDTO(
                preview.title(),
                preview.elements().stream()
                        .map(element -> new HostCaptureElementDTO(
                                element.id(), element.kind(), element.label(), element.parentId(), element.text()))
                        .toList(),
                preview.limitations().stream()
                        .map(limit -> new HostCaptureLimitationDTO(limit.code(), limit.count()))
                        .toList());
    }

    public record HostCaptureElementDTO(
            @NonNull String id,
            @NonNull String kind,
            @NonNull String label,
            @Nullable String parentId,
            @NonNull List<String> text) {}

    public record HostCaptureLimitationDTO(
            @NonNull String code,
            @Schema(requiredMode = RequiredMode.REQUIRED) int count) {}
}
