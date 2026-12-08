package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.workspace.spi.MemberAiPreferences;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;

/** Who may read what of a trial. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialReaders {
    private final ProductItemQuery items;
    private final ReviewRepository reviewRows;
    private final ReviewItemRepository memberships;
    private final MemberAiPreferences preferences;
    private final PersonProcessingSuppression suppression;
    private final TeamItems teamItems;
    private final ProjectTeamMembership teams;
    private final ContentAudienceGuard audience;

    /**
     * Only the team reads its work (ADR 0165, amendments of 2026-12-06): a member, or an admin who is a member. The
     * admin role alone reads no team content. This is the check that a conversation applies to team work: the
     * membership, then the guard for the account's status. A removed item or team refuses the same way, so the
     * refusal says nothing that the caller cannot already see. {@code item} is null for an item that is gone.
     */
    void requireTeamReader(long workspaceId, @Nullable ItemRef item, long accountId) {
        var sourceId = item == null ? null : item.sourceId();
        var team = sourceId == null
                ? null
                : teamItems.teamOf(workspaceId, sourceId).orElse(null);
        if (team != null
                && teams.isCurrentMember(workspaceId, team, accountId)
                && audience.mayReadTeam(workspaceId, team, accountId)) return;
        throw new ErrorResponseException(
                HttpStatus.FORBIDDEN,
                ProblemType.TEAM_WORK_NOT_READABLE.problem(
                        HttpStatus.FORBIDDEN,
                        "Only the team reads its work",
                        "Only a member of this team can try a practice on its work or read such a trial. Try the"
                                + " practice on a synthetic or demo team that you belong to."),
                null);
    }

    /**
     * Whether the admin may read what the trial found through an MCP client, which sends what it reads to the admin's
     * own model (ADR 0110, update of 2026-11-16): the admin started the trial, and every person whose work it read
     * chose Cloud and is not suppressed. The people are those the review attributes the item to, as model routing
     * reads them. Work attributed to nobody, or to an account that is gone, has no one who chose Cloud. It runs with no
     * transaction: a preference read that finds no account must not mark a surrounding one rollback-only.
     */
    boolean mayReadDetail(long workspaceId, UUID trialId, long accountId) {
        var review = reviewRows
                .findByIdAndWorkspaceId(trialId, workspaceId)
                .filter(found -> found.getOrigin() == ReviewOrigin.TRIAL)
                .orElse(null);
        if (review == null || !Objects.equals(review.getRequestedById(), accountId)) return false;
        var item = items.find(workspaceId, review.getItemId()).orElse(null);
        if (item == null
                || (item.sourceId() != null
                        && suppression.isSourceSuppressed(
                                workspaceId, item.kind().value(), item.sourceId()))) return false;
        var members = memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, trialId);
        return !members.isEmpty()
                && members.stream().allMatch(member -> {
                    var developer = member.getDetail() == null
                            ? null
                            : member.getDetail().get("developerId");
                    return developer != null
                            && developer.isIntegralNumber()
                            && chosenCloud(workspaceId, developer.longValue());
                });
    }

    private boolean chosenCloud(long workspaceId, long developerId) {
        if (suppression.isAccountSuppressed(developerId)) return false;
        try {
            return preferences.forDeveloper(workspaceId, developerId).choice() == AiChoice.CLOUD;
        } catch (EntityNotFoundException gone) {
            return false;
        }
    }
}
