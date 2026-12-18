package de.tum.cit.aet.hephaestus.practices.review.setup;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.review.ReviewGate;
import de.tum.cit.aet.hephaestus.practices.review.setup.ReviewSetupRepository.Offered;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a workspace admin offers a team project to review its work with (ADR 0165): a set of practices for one kind of team work.
 * A new offer replaces the team's last setup. Deleting a practice narrows the offer or withdraws it if none remain.
 *
 * <p>Each offer or withdrawal holds the workspace, reads the team mentoring setting again, and then holds the team,
 * as the staff team routes do. Two offers to one team run one after the other.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamReviewSetupService {

    private final ReviewSetupRepository setups;
    private final ProjectTeamMembership teams;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceQueries workspaces;
    private final ConfigAuditPort audit;
    private final ItemDescriptorRegistry descriptors;
    private final PracticeRepository practiceRepository;
    private final ReviewGate gate;

    /** The setup that the request key names, new or from an earlier call with the same team and set of practices. */
    public TeamReviewSetupDTO offer(long workspaceId, UUID teamId, List<Long> practiceIds, UUID requestKey) {
        holdTeam(workspaceId, teamId);
        // Use the same order for locks, retries and audit snapshots, regardless of the order in the request.
        var ids = practiceIds.stream().sorted().toList();
        var earlier = setups.findByRequestKey(workspaceId, requestKey);
        if (earlier.isPresent()) return repeated(workspaceId, earlier.get(), teamId, ids);
        return insert(workspaceId, teamId, ids, checked(workspaceId, ids), requestKey);
    }

    /**
     * Sets the team's practices for a caller that names them by slug and sends no request key, such as an MCP client
     * (ADR 0110, update of 2026-12-17). It refuses an unknown team first, then a slug that names no practice in use,
     * then what a new offer refuses. All of it runs under the team's lock: when the standing setup already names
     * exactly these practices, it stays and nothing is written, so a repeated call makes no second setup.
     */
    public TeamReviewSetupDTO set(long workspaceId, UUID teamId, Collection<String> practiceSlugs) {
        holdTeam(workspaceId, teamId);
        // Entity reads hide drafts. The state check keeps out any other practice that is not in use.
        Map<String, Long> inUse = practiceRepository.findByWorkspaceIdAndSlugIn(workspaceId, practiceSlugs).stream()
                .filter(practice -> practice.getState() == PracticeState.ACTIVE)
                .collect(Collectors.toMap(Practice::getSlug, Practice::getId));
        var unknown = practiceSlugs.stream()
                .filter(slug -> !inUse.containsKey(slug))
                .distinct()
                .sorted()
                .toList();
        if (!unknown.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "These slugs name no practice in use: " + String.join(", ", unknown) + ".");
        var ids = inUse.values().stream().sorted().toList();
        var checked = checked(workspaceId, ids);
        var before = current(workspaceId, teamId);
        if (ids.equals(before.practiceIds()))
            return new TeamReviewSetupDTO(Objects.requireNonNull(before.reviewSetupId()), ids);
        // Only a new setup needs a key, and the team's lock already orders the calls.
        return insert(workspaceId, teamId, ids, checked, UUID.randomUUID());
    }

    /** The checks of a new offer, with each practice held so that its delete waits for this transaction. */
    private Checked checked(long workspaceId, List<Long> ids) {
        var practices = ids.stream()
                .map(id -> setups.holdActivePractice(workspaceId, id)
                        .orElseThrow(() -> new EntityNotFoundException("practice", Long.toString(id))))
                .toList();
        var first = practices.getFirst();
        var kind = new ItemKind(first.getKind());
        if (practices.stream().anyMatch(practice -> !kind.value().equals(practice.getKind())))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "Choose practices that review the same kind of team work.");
        var descriptor = descriptors
                .descriptorFor(kind)
                .filter(ItemDescriptor::reviewable)
                .orElse(null);
        if (!kind.isTeamWork() || descriptor == null)
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "Choose practices that review team work, such as a team board.");
        // A practice that the review gate never selects would make every review request of the set fail.
        var unreviewed = practiceRepository.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .filter(practice -> gate.selectable(practice, descriptor).isEmpty())
                .map(Practice::getSlug)
                .sorted()
                .toList();
        if (!unreviewed.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Hephaestus does not review these practices on this team work: " + String.join(", ", unreviewed)
                            + ". Choose practices that Hephaestus reviews.");
        return new Checked(kind, first.getSlug());
    }

    private record Checked(ItemKind kind, String firstSlug) {}

    private TeamReviewSetupDTO insert(long workspaceId, UUID teamId, List<Long> ids, Checked checked, UUID requestKey) {
        UUID setupId = UUID.randomUUID();
        String name = ids.size() == 1 ? checked.firstSlug() : "Team review (" + ids.size() + " practices)";
        if (setups.insertTeamSetupIfAbsent(
                        setupId, workspaceId, name, checked.kind().value(), requestKey)
                == 0) {
            // The same key for another team committed while this waited for it.
            return repeated(
                    workspaceId,
                    setups.findByRequestKey(workspaceId, requestKey).orElseThrow(),
                    teamId,
                    ids);
        }
        var before = current(workspaceId, teamId);
        setups.removeStandingOfTeam(workspaceId, teamId);
        for (long id : ids) setups.insertPractice(workspaceId, setupId, id);
        setups.insertTeam(workspaceId, setupId, teamId);
        record(workspaceId, teamId, before, new TeamReviewSetupAuditSnapshot(setupId, ids));
        return new TeamReviewSetupDTO(setupId, ids);
    }

    /** Withdraws the team's setup. A team without one stays without one. */
    public void withdraw(long workspaceId, UUID teamId) {
        holdTeam(workspaceId, teamId);
        var before = current(workspaceId, teamId);
        if (setups.removeStandingOfTeam(workspaceId, teamId) == 0) return;
        record(workspaceId, teamId, before, TeamReviewSetupAuditSnapshot.NONE);
    }

    /** A practice delete also changes standing offers while team mentoring is off. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void beforePracticeDeletion(long workspaceId, long practiceId) {
        // As in offer, lock the workspace first (held by the caller), then the team or setup, then the practice
        // (locked by the delete). The workspace lock excludes new offers until the cascade finishes.
        record Offer(UUID setupId, UUID teamId) {}
        var offers = new LinkedHashMap<Offer, List<Long>>();
        for (var row : setups.holdStandingOffersOfPractice(workspaceId, practiceId)) {
            var offer = new Offer(row.setupId(), row.teamId());
            offers.computeIfAbsent(offer, ignored -> new ArrayList<>()).add(row.practiceId());
        }
        var withdrawn = new ArrayList<UUID>();
        offers.forEach((offer, ids) -> {
            var remaining = ids.stream().filter(id -> id != practiceId).toList();
            if (remaining.isEmpty()) withdrawn.add(offer.setupId());
            record(
                    workspaceId,
                    offer.teamId(),
                    new TeamReviewSetupAuditSnapshot(offer.setupId(), ids),
                    remaining.isEmpty()
                            ? TeamReviewSetupAuditSnapshot.NONE
                            : new TeamReviewSetupAuditSnapshot(offer.setupId(), remaining));
        });
        if (!withdrawn.isEmpty()) setups.removeSetups(workspaceId, withdrawn);
    }

    private TeamReviewSetupDTO repeated(long workspaceId, Offered earlier, UUID teamId, List<Long> practiceIds) {
        boolean same = !earlier.getRemoved()
                && teamId.equals(earlier.getTeamId())
                && practiceIds.equals(setups.findPracticeIds(workspaceId, earlier.getId()));
        if (!same) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This request already offered another review setup, or one that has changed since. Reload and"
                            + " try again.");
        }
        return new TeamReviewSetupDTO(earlier.getId(), practiceIds);
    }

    private TeamReviewSetupAuditSnapshot current(long workspaceId, UUID teamId) {
        return setups.findStandingOfTeam(workspaceId, teamId).stream()
                .reduce((first, last) -> last)
                .map(setup -> new TeamReviewSetupAuditSnapshot(
                        setup.getId(), setups.findPracticeIds(workspaceId, setup.getId())))
                .orElse(TeamReviewSetupAuditSnapshot.NONE);
    }

    private void record(
            long workspaceId, UUID teamId, TeamReviewSetupAuditSnapshot before, TeamReviewSetupAuditSnapshot after) {
        audit.record(ConfigAuditEntry.updated(ConfigAuditEntityType.TEAM_PROJECT, teamId, workspaceId, before, after));
    }

    private void holdTeam(long workspaceId, UUID teamId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw teamProjectsUnavailable();
        // Read after the lock: the setting can have been turned off while this waited.
        boolean enabled = workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.features().teamMentorEnabled())
                .orElse(false);
        if (!enabled) throw teamProjectsUnavailable();
        if (!teams.holdForChange(workspaceId, teamId)) {
            throw new EntityNotFoundException("team project", teamId.toString());
        }
    }

    private static EntityNotFoundException teamProjectsUnavailable() {
        return new EntityNotFoundException("Team projects are not available in this workspace.");
    }
}
