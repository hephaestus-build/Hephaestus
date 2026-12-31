package de.tum.cit.aet.hephaestus.work.integrations.github.organization;

import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrganizationService {

    private final OrganizationRepository organizations;

    public OrganizationService(OrganizationRepository organizations) {
        this.organizations = organizations;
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
     * An organization that still has the login from before gives it up, because the provider gave it to this one.
     *
     * @param nativeId   the provider's native numeric ID for the organization
     * @param login      the organization login name
     * @param providerId the FK ID of the IdentityProvider entity
     */
    @Transactional
    public Organization upsertIdentity(long nativeId, String login, Long providerId) {
        if (login == null || login.isBlank()) {
            throw new IllegalArgumentException("login required");
        }

        organizations
                .findByLoginIgnoreCaseAndProviderId(login, providerId)
                .filter(holder -> holder.getNativeId() != nativeId)
                .ifPresent(holder -> rename(holder, "RENAMED_" + holder.getId()));
        organizations.insertIfAbsent(nativeId, providerId, login);
        Organization organization =
                organizations.findByNativeIdAndProviderId(nativeId, providerId).orElseThrow();
        if (!login.equals(organization.getLogin())) {
            rename(organization, login);
        }
        return organization;
    }

    private void rename(Organization organization, String login) {
        organization.setLogin(login);
        organizations.saveAndFlush(organization);
    }
}
