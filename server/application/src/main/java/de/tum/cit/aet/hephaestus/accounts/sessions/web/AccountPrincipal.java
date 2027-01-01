package de.tum.cit.aet.hephaestus.accounts.sessions.web;

import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * A principal that is not the app session's {@code Jwt} but acts for one account, such as an editor host's session.
 * It names the account and nothing else: it holds no roles and is never an app session, so it never reads as an
 * instance admin.
 */
@NamedInterface("current-account")
public interface AccountPrincipal extends PersonAct.InstalledPrincipal {

    /** The session that the request's credential belongs to, or null when the principal names none. */
    @Override
    default @Nullable UUID sessionId() {
        return null;
    }

    /** The installed client whose session the request carries, or null when the principal names none. */
    default @Nullable InstalledClientKind clientKind() {
        return null;
    }

    /**
     * The workspace that the request's authenticator verified for this account, or null when it verified none. The
     * workspace filter keeps it: a slug that no longer names this workspace is no redirect for such a request.
     */
    default @Nullable Long verifiedWorkspaceId() {
        return null;
    }
}
