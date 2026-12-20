package de.tum.cit.aet.hephaestus.work.integration.submission;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.core.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.work.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository.SnapshotElement;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionContentDTO;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionContentDTO.TeamElementDTO;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionContentDTO.TeamLeftOutDTO;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionContentDTO.TeamSnapshotDTO;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionDTO;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The versions that a project team submitted, for its current members. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamVersionHistory {

    /** Before every version: no submission is later, and no UUID sorts higher. */
    private static final TimeUuidCursor NEWEST =
            new TimeUuidCursor(Instant.parse("9999-12-31T23:59:59Z"), new UUID(-1, -1));

    private final TeamItemVersionRepository versions;
    private final WorkspaceQueries workspaces;
    private final ContentAudienceGuard guard;
    private final TeamItemAttribution attribution;
    private final JsonMapper mapper;

    /**
     * One page, newest submission first. A version that has ended, or whose work a person-data restriction withholds,
     * stays in the list without its title, and the list never says which. Every refusal reads as a team project that
     * does not exist.
     */
    @Transactional(readOnly = true)
    public CursorPageDTO<TeamVersionDTO> list(
            long workspaceId, UUID teamId, long accountId, @Nullable String cursor, int size) {
        if (!admits(workspaceId, teamId, accountId))
            throw new EntityNotFoundException("Team project", teamId.toString());
        var given = TimeUuidCursor.decode(cursor);
        var position = given == null ? NEWEST : given;
        var rows = versions.findOfTeamBefore(workspaceId, teamId, position.at(), position.id(), size + 1);
        var page = rows.subList(0, Math.min(size, rows.size()));
        var readable = attribution.check(
                workspaceId,
                page.stream().map(TeamVersionDTO::itemId).distinct().toList());
        return new CursorPageDTO<>(
                page.stream()
                        .map(version ->
                                readable.allows(workspaceId, version.itemId()) ? version : withoutContent(version))
                        .toList(),
                rows.size() > size ? positionOf(page.getLast()).encode() : null);
    }

    /**
     * One version as it was captured. A version that has ended, or whose work a person-data restriction withholds, has
     * no title and no content, and the answer never says which. Every refusal reads as a version that does not exist.
     */
    @Transactional(readOnly = true)
    public TeamVersionContentDTO read(long workspaceId, UUID teamId, UUID versionId, long accountId) {
        if (!admits(workspaceId, teamId, accountId)) throw notFound(versionId);
        var version = versions.findOfTeam(workspaceId, teamId, versionId).orElseThrow(() -> notFound(versionId));
        var elements = versions.findAvailableElementsWithText(workspaceId, versionId).stream()
                .collect(Collectors.groupingBy(
                        SnapshotElement::snapshotId,
                        Collectors.mapping(
                                element -> new TeamElementDTO(
                                        element.elementId(),
                                        element.kind(),
                                        element.label(),
                                        element.parentElementId(),
                                        element.text()),
                                Collectors.toList())));
        // Read after the elements: an end is permanent, so a version that still has its content here had its elements.
        var snapshots = versions.findAvailableContent(workspaceId, versionId).stream()
                .map(snapshot -> new TeamSnapshotDTO(
                        snapshot.getSnapshotId(),
                        new String(snapshot.getContent(), StandardCharsets.UTF_8),
                        elements.getOrDefault(snapshot.getSnapshotId(), List.of()),
                        List.of(mapper.readValue(snapshot.getLimitations(), TeamLeftOutDTO[].class))))
                .toList();
        // Checked after the content, so that a restriction that starts beside this read withholds it.
        boolean withheld =
                !attribution.check(workspaceId, List.of(version.itemId())).allows(workspaceId, version.itemId());
        if (withheld || snapshots.isEmpty()) return new TeamVersionContentDTO(withoutContent(version), List.of());
        return new TeamVersionContentDTO(version, snapshots);
    }

    private static TeamVersionDTO withoutContent(TeamVersionDTO version) {
        return new TeamVersionDTO(
                version.versionId(), version.itemId(), version.number(), null, version.submittedAt(), false);
    }

    /** The guard also refuses while team mentoring is off. */
    private boolean admits(long workspaceId, UUID teamId, long accountId) {
        return workspaces
                        .findById(workspaceId)
                        .filter(WorkspaceQueries.ReviewWorkspace::active)
                        .isPresent()
                && guard.mayReadTeam(workspaceId, teamId, accountId);
    }

    private static EntityNotFoundException notFound(UUID versionId) {
        return new EntityNotFoundException("TeamItemVersion", versionId.toString());
    }

    private static TimeUuidCursor positionOf(TeamVersionDTO version) {
        return new TimeUuidCursor(version.submittedAt(), version.versionId());
    }
}
