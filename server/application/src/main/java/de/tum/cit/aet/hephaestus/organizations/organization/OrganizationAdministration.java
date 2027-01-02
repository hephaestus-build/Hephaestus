package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.FirstAdministratorClaims;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.FirstAdministratorClaims.PendingFirstAdminDTO;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.organizations.organization.OrganizationAdminController.ChangeOrganizationRequestDTO;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final FirstAdministratorClaims claims;
    private final TransactionTemplate transactions;
    private final AuthEventLogger audit;
    private final AccountRoleHold roles;
    private final Clock clock;

    @Transactional
    public Organization change(long actor, long id, ChangeOrganizationRequestDTO command) {
        var current = requireFirstHost();
        var first = organizations.findByFirstTrue().orElseThrow();
        if (first.getId() != current.id()
                || !first.getHost().equals(current.host())
                || roles.hold(actor) != AccountRoleHold.HeldRole.INSTANCE_ADMIN) {
            throw new AccessDeniedException("Only an instance admin can change an organization.");
        }
        var target = organizations.lockById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (target.getVersion() != command.version()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The organization changed. Reload the page and try again.");
        }
        var details = "\"organizationId\":" + id + ",\"action\":\"" + command.action() + "\"";
        try {
            switch (command.action()) {
                case RENAME -> {
                    var name = command.name();
                    if (name == null || name.isBlank())
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a name for the organization.");
                    if (target.getName().equals(name.strip())) return target;
                    target.rename(name);
                }
                case CHANGE_HOST -> {
                    var host = requireHost(command.host());
                    if (target.getHost().equals(host)) return target;
                    requireSeparate(id, host);
                    target.move(host);
                    details += ",\"passkeysRemoved\":" + rows.forgetPasskeys(id);
                }
                case SUSPEND -> target.suspend();
                case RESUME -> target.resume();
                case REQUEST_ERASURE -> target.requestErasure(clock.instant());
                case CANCEL_ERASURE -> target.cancelErasure(clock.instant());
            }
        } catch (IllegalStateException refused) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This change is unavailable for the organization in its current state.",
                    refused);
        }
        organizations.flush();
        if (!audit.event(AuthEvent.EventType.ORGANIZATION_CHANGED, AuthEvent.Result.SUCCESS)
                .actingAccount(actor)
                .details("{" + details + "}")
                .recordNowInCurrentTransaction()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the change. Try again.");
        }
        return target;
    }

    @Transactional(readOnly = true)
    public Page<Organization> list(int page, int size) {
        requireFirstHost();
        return organizations.findAll(PageRequest.of(page, size, Sort.by("id")));
    }

    public Organization create(
            long actor, String name, String host, LoginProviderService.Draft signIn, String subject) {
        var current = requireFirstHost();
        requireHost(host);
        requireSubject(signIn.type(), subject);
        var install = providers.prepareFirstSignIn(signIn);
        long id = rows.nextId();
        var target = new OrganizationContext(id, host, false);
        return target.fromFirstHost()
                .call(() -> Objects.requireNonNull(transactions.execute(status -> {
                    var first = organizations.findByFirstTrue().orElseThrow();
                    if (current.id() != first.getId() || !current.host().equals(first.getHost()))
                        throw new AccessDeniedException("Open the first organization to manage the instance.");
                    requireSeparate(id, host);
                    rows.insert(id, name.strip(), host);
                    recordAssignment(actor, true);
                    long server = install.install(
                            (type, url) -> servers.createIdentityProvider(IdentityProviderType.valueOf(type), url));
                    claims.designate(server, subject);
                    recordLocal(AuthEvent.EventType.ORGANIZATION_CREATED);
                    return organizations.findById(id).orElseThrow();
                })));
    }

    private static String requireHost(@Nullable String host) {
        if (host == null
                || !OrganizationContext.validHost(host)
                || host.contains(":")
                || !host.contains(".")
                || host.chars().noneMatch(Character::isLetter)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Enter a domain name without a protocol or port.");
        }
        return host;
    }

    private void requireSeparate(long id, String host) {
        if (organizations.overlaps(id, host)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Choose a host that is separate from the other organizations’ passkey domains.");
        }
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
                .fromFirstHost()
                .call(() -> Objects.requireNonNull(transactions.execute(status -> claims.pendingServer())));
    }

    public void assign(long actor, long id, String subject) {
        target(id)
                .fromFirstHost()
                .call(() -> transactions.execute(status -> {
                    var pending = claims.pendingServer().orElseThrow(OrganizationAdministration::alreadyAssigned);
                    requireSubject(pending.type(), subject);
                    recordAssignment(actor, false);
                    if (claims.reassign(subject) != 1) throw alreadyAssigned();
                    return true;
                }));
    }

    private static ResponseStatusException alreadyAssigned() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The first administrator has already signed in.");
    }

    private void recordAssignment(long actor, boolean created) {
        if (!claims.recordAssignment(actor, created)) {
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
