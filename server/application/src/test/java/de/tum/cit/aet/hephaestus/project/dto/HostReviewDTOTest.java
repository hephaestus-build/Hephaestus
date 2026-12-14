package de.tum.cit.aet.hephaestus.project.dto;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedSnapshots.ElementRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.project.dto.HostReviewDTO.HostObservationCitationDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostReviewDTO.HostReviewObservationDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostReviewDTO.HostReviewProblemDTO;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class HostReviewDTOTest {

    private static final UUID REVIEW = UUID.randomUUID();
    private static final UUID TEAM = UUID.randomUUID();
    private static final UUID VERSION = UUID.randomUUID();
    private static final long ITEM = 41L;
    private static final UUID SNAPSHOT = UUID.randomUUID();
    private static final Instant RECORDED = Instant.parse("2026-12-01T10:00:00Z");

    /** A host shows the server's text, so every name that the port can send needs one. */
    @Test
    void shouldHaveATextForEveryStatusOutcomeAndSeverityThatTheReviewReadCanSend() {
        Map<String, Set<String>> groups = Map.of(
                "status", TeamReviewObservations.STATUSES,
                "outcome", TeamReviewObservations.OUTCOMES,
                "severity", TeamReviewObservations.SEVERITIES);

        groups.forEach((group, names) -> names.forEach(
                name -> assertThat(HostReviewDTO.text(group, name)).isNotBlank()));
        assertThat(HostReviewDTO.text("status", "COMPLETE")).isEqualTo("Review complete");
        assertThat(HostReviewDTO.text("outcome", "NOT_MET")).isEqualTo("Not met");
        assertThat(HostReviewDTO.text("severity", "MAJOR")).isEqualTo("Major");
    }

    @Test
    void shouldNameEachCitedElementByItsStoredLabelAndKeepACitationWhoseSnapshotIsGone() {
        UUID observation = UUID.randomUUID();
        UUID problem = UUID.randomUUID();
        var page = new TeamReviewObservations.Page(
                REVIEW,
                TEAM,
                ITEM,
                VERSION,
                2,
                "COMPLETE",
                true,
                List.of(new TeamReviewObservations.Observation(
                        observation,
                        "cup-return",
                        "Cup return",
                        "NOT_MET",
                        "The board names no owner.",
                        RECORDED,
                        List.of(new TeamReviewObservations.Problem(problem, "MAJOR", "No owner")),
                        List.of(
                                new TeamReviewObservations.Anchor(VERSION, SNAPSHOT, "1:2"),
                                new TeamReviewObservations.Anchor(VERSION, SNAPSHOT, "1:3"),
                                new TeamReviewObservations.Anchor(VERSION, null, "1:4")))),
                null);

        var review = HostReviewDTO.from(page, Map.of(new ElementRef(SNAPSHOT, "1:2"), "Who returns the mugs"));

        assertThat(review)
                .isEqualTo(new HostReviewDTO(
                        REVIEW,
                        ITEM,
                        VERSION,
                        2,
                        "Review complete",
                        "Only current members of your team can see this review’s observations.",
                        true,
                        null,
                        List.of(new HostReviewObservationDTO(
                                observation,
                                "Cup return",
                                "Not met",
                                "The board names no owner.",
                                RECORDED,
                                List.of(new HostReviewProblemDTO(problem, "Major", "No owner")),
                                List.of(
                                        new HostObservationCitationDTO(
                                                VERSION, SNAPSHOT, "1:2", "Who returns the mugs"),
                                        new HostObservationCitationDTO(VERSION, SNAPSHOT, "1:3", null),
                                        new HostObservationCitationDTO(VERSION, null, "1:4", null))))));
    }

    @Test
    void shouldSayEvidenceNoLongerAvailableOnceTheVersionHasEnded() {
        var page = new TeamReviewObservations.Page(REVIEW, TEAM, ITEM, VERSION, 2, "COMPLETE", false, List.of(), null);

        assertThat(HostReviewDTO.from(page, Map.of()))
                .isEqualTo(new HostReviewDTO(
                        REVIEW,
                        ITEM,
                        VERSION,
                        2,
                        "Review complete",
                        "Only current members of your team can see this review’s observations.",
                        false,
                        "Evidence no longer available",
                        List.of()));
    }
}
