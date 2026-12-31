package de.tum.cit.aet.hephaestus.work.scm.workspace.place;

import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Which teams and groups an admin hid from the members. The keys are those of {@link ScmPlaces}. */
@Service
@RequiredArgsConstructor
public class TeamVisibility {
    private final WorkspaceMirror mirror;
    private final TeamRepository teams;
    private final WorkspaceTeamSettingsService settings;

    /** A team inside a hidden one is not in the answer. */
    @Transactional(readOnly = true)
    public Set<String> hidden(long workspaceId) {
        var hidden = settings.getHiddenTeamIds(workspaceId);
        if (hidden.isEmpty()) return Set.of();
        return teamIds(workspaceId).entrySet().stream()
                .filter(entry -> hidden.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    /** The caller proves that the admin sees the team. Returns false if there is no team behind the key. */
    @Transactional
    public boolean hide(long workspaceId, String key, boolean hidden) {
        var team = teamIds(workspaceId).get(key);
        return team != null
                && settings.updateTeamVisibility(workspaceId, team, hidden).isPresent();
    }

    /** The team behind each key. A connected GitLab group is a root and a team, and has one key. */
    private Map<String, Long> teamIds(long workspaceId) {
        var ids = new HashMap<String, Long>();
        for (var root : mirror.roots(workspaceId)) {
            var organization = root.organization();
            long providerId = organization.getProviderId();
            var source = Objects.requireNonNull(root.page().sources().get(providerId));
            for (var team : teams.findAllByOrganizationIdAndProviderId(organization.getId(), providerId)) {
                boolean twin = team.getNativeId().equals(organization.getNativeId());
                if (twin && !source.manifest().rootIsTeam()) continue;
                ids.put(
                        twin
                                ? PlaceReader.key(source.kind(), ScmPlaces.ROOT, organization.getId())
                                : PlaceReader.key(source.kind(), ScmPlaces.TEAM, team.getId()),
                        team.getId());
            }
        }
        return ids;
    }
}
