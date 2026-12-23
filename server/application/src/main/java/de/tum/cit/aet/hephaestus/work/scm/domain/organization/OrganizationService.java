package de.tum.cit.aet.hephaestus.work.scm.domain.organization;

import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrganizationService {

    private final OrganizationRepository organizations;
    private final TeamRepository teams;

    public OrganizationService(OrganizationRepository organizations, TeamRepository teams) {
        this.organizations = organizations;
        this.teams = teams;
    }

    /** The id of the organization with this immutable native id at a provider, if Hephaestus mirrors it. */
    @Transactional(readOnly = true)
    public Optional<Long> findId(long nativeId, Long providerId) {
        return organizations.findByNativeIdAndProviderId(nativeId, providerId).map(Organization::getId);
    }

    /** The immutable native id at its provider of the organization with this id. */
    @Transactional(readOnly = true)
    public Optional<Long> findNativeId(long id) {
        return organizations.findById(id).map(Organization::getNativeId);
    }

    /**
     * Ensure an organization row exists (by stable native id + provider) and keep its login up to date (rename-safe).
     * A team names the login of its organization, so the teams take the new login in the same transaction. An
     * organization that still has the login from before gives it up, because the provider gave it to this one.
     *
     * @param nativeId   the provider's native numeric ID for the organization
     * @param login      the organization login name
     * @param providerId the FK ID of the IdentityProvider entity
     */
    @Transactional
    public Organization upsertIdentity(long nativeId, String login, Long providerId) {
        return upsert(nativeId, login, providerId);
    }

    /**
     * {@link #upsertIdentity} for an organization that a workspace knew under {@code earlierLogin}. Teams can still have
     * that login when no organization has it, and they follow too.
     */
    @Transactional
    public void follow(long nativeId, String earlierLogin, String login, Long providerId) {
        upsert(nativeId, login, providerId);
        if (organizations
                .findByLoginIgnoreCaseAndProviderId(earlierLogin, providerId)
                .isEmpty()) {
            teams.moveAllForWrite(earlierLogin, login, providerId);
        }
    }

    private Organization upsert(long nativeId, String login, Long providerId) {
        if (login == null || login.isBlank()) {
            throw new IllegalArgumentException("login required");
        }

        organizations
                .findByLoginIgnoreCaseAndProviderId(login, providerId)
                .filter(holder -> holder.getNativeId() != nativeId)
                .ifPresent(holder -> rename(holder, "RENAMED_" + holder.getId(), providerId));
        organizations.insertIfAbsent(nativeId, providerId, login);
        Organization organization =
                organizations.findByNativeIdAndProviderId(nativeId, providerId).orElseThrow();
        if (!login.equals(organization.getLogin())) {
            rename(organization, login, providerId);
        }
        return organization;
    }

    private void rename(Organization organization, String login, Long providerId) {
        teams.moveAllForWrite(organization.getLogin(), login, providerId);
        organization.setLogin(login);
        organizations.saveAndFlush(organization);
    }
}
