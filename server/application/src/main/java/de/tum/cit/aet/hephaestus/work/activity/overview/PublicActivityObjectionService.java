package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.HiddenContributorDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class PublicActivityObjectionService {
    private final WorkspaceMemberships memberships;
    private final ActivityPeopleQueryRepository people;
    private final PersonDataCopyFence copyFence;
    private final Removals removals;

    /** The people an admin hid who have no membership: the only ones no other screen can show again. */
    @Transactional(readOnly = true)
    public List<HiddenContributorDTO> hiddenContributors(long workspaceId) {
        return people.findHiddenContributors(workspaceId).stream()
                .map(row -> new HiddenContributorDTO(
                        row.getId(),
                        row.getLogin(),
                        "",
                        row.getAvatarUrl(),
                        Objects.requireNonNullElse(row.getName(), row.getLogin()),
                        row.getHtmlUrl()))
                .toList();
    }

    @Transactional
    public void hide(long workspaceId, long userId, boolean hide) {
        copyFence.holdForCapture();
        if (!people.canClassify(workspaceId, userId)) throw new EntityNotFoundException("Contributor", userId);
        long accountId = memberships.accountIdForUser(userId);
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT))
            throw new EntityNotFoundException("Contributor", userId);
        memberships.setContributorHidden(workspaceId, accountId, hide);
    }
}
