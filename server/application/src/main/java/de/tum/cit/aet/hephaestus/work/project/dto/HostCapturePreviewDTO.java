package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionPreviewDTO.HostSubmissionElementDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionPreviewDTO.HostSubmissionLimitationDTO;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Preview;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a submission of the draft would store, read by the same indexer; a preview stores nothing. */
public record HostCapturePreviewDTO(
        @Nullable String title,
        @NonNull List<HostSubmissionElementDTO> elements,
        @NonNull List<HostSubmissionLimitationDTO> limitations,

        @Schema(
                description =
                        "What a host shows before the member sends the board: it can contain other people's notes,"
                                + " and they also go to the AI model of the workspace. A capture names no author, so the text"
                                + " is the same for every board.")
        @NonNull
        String otherPeopleText) {

    public static HostCapturePreviewDTO from(Preview preview) {
        var read = HostSubmissionPreviewDTO.from(preview);
        return new HostCapturePreviewDTO(
                read.title(), read.elements(), read.limitations(), MentoringCopy.text("host.capture.other-people"));
    }
}
