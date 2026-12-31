package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.MergeRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One piece of work at the address of GitLab: what every tool says of its work, and the content of GitLab. */
@Schema(name = "GitLabWorkPage")
record GitLabWorkPageDTO(
        @NonNull WorkItemPageDTO work,
        @NonNull MergeRequestDetailDTO detail,

        @NonNull @Schema(description = "What happened to it, the latest first")
        List<SourceOccurrenceDTO> history,

        @Nullable @Schema(description = "True if older events than the listed ones are stored; absent otherwise")
        Boolean earlier) {}
