package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds a person's app place under the owner that the caller bound. The workspace mount's place belongs to the person,
 * but it is read only while they are a current member of its workspace: a member who leaves keeps the rows, which the
 * person-data export lists, and loses the read.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MentorPlaces {
    private final MentorPlaceRepository places;
    private final AuthorityGenerations authority;

    /** The person's own place, which no workspace holds. */
    public Optional<UUID> personal(long account) {
        return places.findPersonal(account);
    }

    /**
     * The person's place under the workspace mount, while the membership holds until the transaction ends. Missing when
     * the workspace is not active, the person is not a current member, or a member has no place there. Busy while a
     * writer holds the workspace row, which every membership narrowing writes: the caller may read again, and must not
     * take it for a missing place.
     */
    public Hold<UUID> workspace(long account, long workspace) {
        return switch (authority.holdMember(workspace, account)) {
            case Hold.Held<Long> _ ->
                places.findInWorkspace(account, workspace)
                        .<Hold<UUID>>map(Hold.Held::new)
                        .orElseGet(Hold::missing);
            case Hold.Missing<Long> _ -> Hold.missing();
            case Hold.Busy<Long> _ -> new Hold.Busy<>();
        };
    }
}
