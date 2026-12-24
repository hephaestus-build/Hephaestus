package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionPreviewDTO.HostSubmissionElementDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionPreviewDTO.HostSubmissionLimitationDTO;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Preview;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a submission of the draft would store, read by the same indexer; a preview stores nothing. */
public record HostCapturePreviewDTO(
        @Nullable String title,
        @NonNull List<HostSubmissionElementDTO> elements,
        @NonNull List<HostSubmissionLimitationDTO> limitations) {

    public static HostCapturePreviewDTO from(Preview preview) {
        var read = HostSubmissionPreviewDTO.from(preview);
        return new HostCapturePreviewDTO(read.title(), read.elements(), read.limitations());
    }
}
