package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.organization.OrganizationAdminController.ChangeOrganizationRequestDTO;
import de.tum.cit.aet.hephaestus.accounts.organization.OrganizationAdminController.PendingFirstAdminDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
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
    private final JdbcClient jdbc;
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
        try {
            switch (command.action()) {
                case RENAME -> {
                    var name = command.name();
                    if (name == null || name.isBlank())
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a name for the organization.");
                    if (target.getName().equals(name.strip())) return target;
                    target.rename(name);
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
                .details("{\"organizationId\":" + id + ",\"action\":\"" + command.action() + "\"}")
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
        if (!OrganizationContext.validHost(host)
                || host.contains(":")
                || !host.contains(".")
                || host.chars().noneMatch(Character::isLetter)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Enter a domain name without a protocol or port.");
        }
        requireSubject(signIn.type(), subject);
        var install = providers.prepareFirstSignIn(signIn);
        long id = jdbc.sql("SELECT nextval(pg_get_serial_sequence('organization','id'))")
                .query(Long.class)
                .single();
        var target = new OrganizationContext(id, host, false);
        return target.fromFirstHost()
                .call(() -> Objects.requireNonNull(transactions.execute(status -> {
                    var first = organizations.findByFirstTrue().orElseThrow();
                    if (current.id() != first.getId() || !current.host().equals(first.getHost()))
                        throw new AccessDeniedException("Open the first organization to manage the instance.");
                    if (organizations.overlaps(host)) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "Choose a host that is separate from the other organizations’ passkey domains.");
                    }
                    jdbc.sql("INSERT INTO organization(id,name,host) VALUES (?,?,?)")
                            .params(id, name.strip(), host)
                            .update();
                    recordAssignment(actor, true);
                    var provider = install.install(
                            (type, url) -> servers.createIdentityProvider(IdentityProviderType.valueOf(type), url));
                    jdbc.sql("INSERT INTO first_admin(server_id,subject) VALUES (?,?)")
                            .params(provider.getServerId(), subject)
                            .update();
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
                .fromFirstHost()
                .call(() -> Objects.requireNonNull(transactions.execute(status -> pendingServer())));
    }

    private Optional<PendingFirstAdminDTO> pendingServer() {
        return jdbc.sql("""
            SELECT p.type,p.base_url FROM first_admin a JOIN login_provider p
              ON p.organization_id=a.organization_id AND p.server_id=a.server_id
             WHERE a.organization_id=current_organization()
            """)
                .query((row, index) -> new PendingFirstAdminDTO(
                        ProviderType.valueOf(Objects.requireNonNull(row.getString("type"))),
                        Objects.requireNonNull(row.getString("base_url"))))
                .optional();
    }

    public void assign(long actor, long id, String subject) {
        target(id)
                .fromFirstHost()
                .call(() -> transactions.execute(status -> {
                    var pending = pendingServer().orElseThrow(OrganizationAdministration::alreadyAssigned);
                    requireSubject(pending.type(), subject);
                    recordAssignment(actor, false);
                    if (jdbc.sql("UPDATE first_admin SET subject=? WHERE organization_id=current_organization()")
                                    .param(subject)
                                    .update()
                            != 1) throw alreadyAssigned();
                    return true;
                }));
    }

    private static ResponseStatusException alreadyAssigned() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The first administrator has already signed in.");
    }

    private void recordAssignment(long actor, boolean created) {
        jdbc.sql("SELECT set_config('hephaestus.first_admin_actor', ?, true)")
                .param(Long.toString(actor))
                .query(String.class)
                .single();
        if (!jdbc.sql("SELECT audit_first_admin(?)")
                .param(created)
                .query(Boolean.class)
                .single()) {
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
