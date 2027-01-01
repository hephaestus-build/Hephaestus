package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.organization.OrganizationAdminController.PendingFirstAdminDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class OrganizationAdministration {
    private final CustomerOrganizationRepository organizations;
    private final LoginProviderService providers;
    private final IdentityProviderLookup.Registration servers;
    private final OrganizationRows rows;
    private final TransactionTemplate transactions;
    private final AuthEventLogger audit;

    @Transactional(readOnly = true)
    public Page<Organization> list(int page, int size) {
        requireFirstHost();
        return organizations.findAll(PageRequest.of(page, size, Sort.by("id")));
    }

    public Organization create(
            long actor, String name, String host, LoginProviderService.Draft signIn, String subject) {
        var current = requireFirstHost();
        if (!OrganizationContext.validHost(host)
                || host.contains(":")
                || !host.contains(".")
                || host.chars().noneMatch(Character::isLetter)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Enter a domain name without a protocol or port.");
        }
        requireSubject(signIn.type(), subject);
        var install = providers.prepareFirstSignIn(signIn);
        long id = rows.nextId();
        var target = new OrganizationContext(id, host, false);
        return target.enrollFromFirstHost(() -> Objects.requireNonNull(transactions.execute(status -> {
            var first = organizations.findByFirstTrue().orElseThrow();
            if (current.id() != first.getId() || !current.host().equals(first.getHost()))
                throw new AccessDeniedException("Open the first organization to manage the instance.");
            if (organizations.overlaps(host)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Choose a host that is separate from the other organizations’ passkey domains.");
            }
            rows.insert(id, name.strip(), host);
            recordAssignment(actor, true);
            var provider = install.install(
                    (type, url) -> servers.createIdentityProvider(IdentityProviderType.valueOf(type), url));
            rows.designate(provider.getServerId(), subject);
            recordLocal(AuthEvent.EventType.ORGANIZATION_CREATED);
            return organizations.findById(id).orElseThrow();
        })));
    }

    private static void requireSubject(ProviderType type, String subject) {
        if (type != ProviderType.OIDC && !subject.matches("[1-9][0-9]{0,18}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select an account from the sign-in server.");
        }
    }

    private OrganizationContext target(long id) {
        requireFirstHost();
        var row = organizations
                .findById(id)
                .filter(o -> !o.isFirst() && o.getState() == Organization.State.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new OrganizationContext(id, row.getHost(), false);
    }

    public Optional<PendingFirstAdminDTO> pending(long id) {
        return target(id)
                .enrollFromFirstHost(
                        () -> Objects.requireNonNull(transactions.execute(status -> rows.pendingServer())));
    }

    public void assign(long actor, long id, String subject) {
        target(id)
                .enrollFromFirstHost(() -> transactions.execute(status -> {
                    var pending = rows.pendingServer().orElseThrow(OrganizationAdministration::alreadyAssigned);
                    requireSubject(pending.type(), subject);
                    recordAssignment(actor, false);
                    if (rows.reassign(subject) != 1) throw alreadyAssigned();
                    return true;
                }));
    }

    private static ResponseStatusException alreadyAssigned() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The first administrator has already signed in.");
    }

    private void recordAssignment(long actor, boolean created) {
        if (!rows.recordAssignment(actor, created)) {
            throw new AccessDeniedException("Only an instance admin can assign the first administrator.");
        }
        recordLocal(AuthEvent.EventType.FIRST_ADMIN_ASSIGNED);
    }

    private void recordLocal(AuthEvent.EventType event) {
        if (!audit.event(event, AuthEvent.Result.SUCCESS).recordNowInCurrentTransaction()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the new administrator. Try again.");
        }
    }

    private static OrganizationContext requireFirstHost() {
        return OrganizationContext.current()
                .filter(OrganizationContext::first)
                .orElseThrow(() -> new AccessDeniedException("Open the first organization to manage the instance."));
    }
}
