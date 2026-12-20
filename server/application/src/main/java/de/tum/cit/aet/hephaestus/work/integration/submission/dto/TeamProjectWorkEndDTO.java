package de.tum.cit.aet.hephaestus.work.integration.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** How long one team project's submitted work is kept, inside the workspace's end. */
public record TeamProjectWorkEndDTO(
        @Schema(
                description = "The team project's own end. Absent while none is set: a version submitted then ends at"
                        + " the default project end's keep-until or 365 days after its submission, whichever is earlier."
                        + " Without a default project end, it ends 365 days after its submission.")
        @Nullable
        LocalDate endsOn,

        @Schema(
                description = "The cutoff for new submissions: the earlier of the keep-untils of the project's end"
                        + " and the workspace's end, under the keep period the instance has now. A keep-until is the"
                        + " start of the day after an end plus the keep period, in UTC. A version submitted now ends"
                        + " here or 365 days after it is submitted, whichever is earlier. Absent while neither end is"
                        + " set. A stored version keeps the end it was given, so after a change of the keep period it"
                        + " can end later than this. earliestStoredEnd shows the earliest stored end.")
        @Nullable
        Instant keepUntil,

        @Schema(description = "How long the instance keeps work after an end, as an ISO-8601 period.") @NonNull
        String keepAfterEnd,

        @Schema(
                description = "The earliest end of a version of the project that its members can still read. It can"
                        + " differ from keepUntil both ways: a stored end never moves later, and a changed keep period"
                        + " reaches a stored version only when an end is set again. Absent when no such version"
                        + " exists.")
        @Nullable
        Instant earliestStoredEnd) {}
