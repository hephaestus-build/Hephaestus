package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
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

    /** The person's place under the workspace mount, while the membership holds until the transaction ends. */
    public Optional<UUID> workspace(long account, long workspace) {
        if (authority.holdMember(workspace, account).isEmpty()) return Optional.empty();
        return places.findInWorkspace(account, workspace);
    }
}
