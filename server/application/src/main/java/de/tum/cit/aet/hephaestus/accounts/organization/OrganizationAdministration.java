package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class OrganizationAdministration {
    private final CustomerOrganizationRepository organizations;
    private final AccountRepository accounts;
    private final AuthEventLogger audit;

    @Transactional(readOnly = true)
    public Page<Organization> list(int page, int size) {
        requireFirstHost();
        return organizations.findAll(PageRequest.of(page, size, Sort.by("id")));
    }

    @Transactional
    public Organization create(long actor, String name, String host) {
        var current = requireFirstHost();
        if (!OrganizationContext.validHost(host)
                || host.contains(":")
                || !host.contains(".")
                || host.chars().noneMatch(Character::isLetter)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Enter a domain name without a protocol or port.");
        }
        var first = organizations.findByFirstTrue().orElseThrow();
        if (current.id() != first.getId()
                || !current.host().equals(first.getHost())
                || accounts.lockActiveRoleForShare(actor)
                        .filter(Account.AppRole.APP_ADMIN.name()::equals)
                        .isEmpty()) {
            throw new AccessDeniedException("Only an instance admin can create an organization.");
        }
        if (organizations.overlaps(host)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Choose a host that is separate from the other organizations’ passkey domains.");
        }
        var organization = organizations.saveAndFlush(new Organization(name, host, false));
        if (!audit.event(AuthEvent.EventType.ORGANIZATION_CREATED, AuthEvent.Result.SUCCESS)
                .actingAccount(actor)
                .details("{\"organizationId\":" + organization.getId() + "}")
                .recordNowInCurrentTransaction()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the new organization. Try again.");
        }
        return organization;
    }

    private static OrganizationContext requireFirstHost() {
        return OrganizationContext.current()
                .filter(OrganizationContext::first)
                .orElseThrow(() -> new AccessDeniedException("Open the first organization to manage the instance."));
    }
}
