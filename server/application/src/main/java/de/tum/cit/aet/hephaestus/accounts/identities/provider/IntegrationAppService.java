package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppConnections;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistration;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.IntegrationAppRepository.Registered;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class IntegrationAppService implements AppRegistrations {
    private final EntityManager entities;
    private final IntegrationAppRepository store;
    private final AppConnections connections;
    private final AppRegistrations.Locks locks;
    private final List<AppRegistration> providers;
    private final SystemSecrets secrets;
    private final AuthEventLogger audit;
    private final Clock clock;

    public enum Administration {
        ORGANIZATION,
        INSTANCE
    }

    private record Scope(
            @Nullable Long organization, @Nullable Long workspace) {
        static Scope of(Administration administration) {
            var current = OrganizationContext.current().orElseThrow();
            if (administration == Administration.ORGANIZATION) return new Scope(current.id(), null);
            if (!current.first())
                throw new AccessDeniedException("Open the first organization to manage the instance.");
            return new Scope(null, null);
        }

        static Scope workspace(long id) {
            return new Scope(OrganizationContext.current().orElseThrow().id(), id);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AppRegistrationsDTO list(long workspaceId) {
        return list(Scope.workspace(workspaceId));
    }

    @Override
    public IntegrationAppDTO create(long workspaceId, RegisterAppDTO request) {
        return create(Scope.workspace(workspaceId), request);
    }

    @Override
    public IntegrationAppDTO update(long workspaceId, UUID id, UpdateAppDTO request) {
        return update(Scope.workspace(workspaceId), id, request);
    }

    @Override
    public void eraseWorkspace(long workspaceId) {
        entities.flush();
        // The database removed the app from the connections, and a connection read before would write it back.
        if (store.eraseWorkspace(workspaceId) > 0) entities.clear();
    }

    @Override
    public void remove(long workspaceId, UUID id) {
        remove(Scope.workspace(workspaceId), id);
    }

    @Transactional(readOnly = true)
    public AppRegistrationsDTO list(Administration scope) {
        return list(Scope.of(scope));
    }

    public IntegrationAppDTO create(Administration scope, RegisterAppDTO request) {
        return create(Scope.of(scope), request);
    }

    public IntegrationAppDTO update(Administration scope, UUID id, UpdateAppDTO request) {
        return update(Scope.of(scope), id, request);
    }

    public void remove(Administration scope, UUID id) {
        remove(Scope.of(scope), id);
    }

    private AppRegistrationsDTO list(Scope scope) {
        var declarations = providers.stream()
                .map(p -> new AppProviderDTO(
                        p.kind().name(),
                        p.servers().stream().map(ServerAddress::value).sorted().toList(),
                        sorted(p.scopes()),
                        sorted(p.optionalScopes()),
                        p.signingSecret()))
                .sorted(Comparator.comparing(AppProviderDTO::kind))
                .toList();
        return new AppRegistrationsDTO(
                declarations,
                store.registered(scope.organization(), scope.workspace()).stream()
                        .filter(r ->
                                providers.stream().anyMatch(p -> p.kind().name().equals(r.kind())))
                        .map(row -> view(scope, row, load(row.id())))
                        .toList());
    }

    private static List<String> sorted(Set<String> values) {
        return values.stream().sorted().toList();
    }

    private IntegrationApp load(UUID id) {
        return Objects.requireNonNull(entities.find(IntegrationApp.class, id));
    }

    private IntegrationAppDTO view(Scope scope, Registered row, IntegrationApp app) {
        List<AppConnectionDTO> affected =
                scope.organization() == null ? List.of() : connections.activeForApp(row.id(), scope.workspace());
        var dependents = connections.dependents(row.id());
        return new IntegrationAppDTO(
                app.getId(),
                row.kind(),
                row.server().value(),
                app.getClientId(),
                app.getNativeAppId(),
                app.getClientSecretSetAt(),
                app.getSigningSecretSetAt(),
                app.getDisabledAt() == null,
                app.getVersion(),
                dependents.connections(),
                dependents.signIns(),
                dependents.linkedAccounts(),
                affected,
                Arrays.stream(app.getScopes().split("[,\\s]+"))
                        .filter(s -> !s.isBlank())
                        .sorted()
                        .toList());
    }

    private AppRegistration provider(String kind) {
        return providers.stream()
                .filter(p -> p.kind().name().equals(kind))
                .findFirst()
                .orElseThrow(() -> new InvalidInputException("Choose a supported integration."));
    }

    private List<Registered> beforeChange(Scope scope) {
        if (!locks.holdForChange(scope.workspace())) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return store.registered(scope.organization(), scope.workspace());
    }

    private static Registered require(List<Registered> rows, UUID id) {
        return rows.stream()
                .filter(r -> r.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static void requireAvailable(List<Registered> rows, String kind, ServerAddress server) {
        if (rows.stream()
                .anyMatch(
                        r -> r.enabled() && r.kind().equals(kind) && r.server().equals(server)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Disable the existing app for this server first.");
    }

    private static String scopes(AppRegistration provider, @Nullable Set<String> selected) {
        var granted = new TreeSet<>(provider.scopes());
        if (selected != null) {
            if (!provider.optionalScopes().containsAll(selected))
                throw new InvalidInputException("Choose only the permissions that this app offers.");
            granted.addAll(selected);
        }
        return String.join(" ", granted);
    }

    private static String credential(@Nullable String value) {
        if (value == null
                || value.isBlank()
                || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl))
            throw new InvalidInputException("Enter the credential without surrounding spaces or line breaks.");
        return value;
    }

    private IntegrationAppDTO create(Scope scope, RegisterAppDTO request) {
        var declaration = provider(request.kind());
        var address = ServerAddress.parse(request.serverUrl())
                .filter(declaration.servers()::contains)
                .orElseThrow(() -> new InvalidInputException("Choose a server that this instance allows."));
        var rows = beforeChange(scope);
        requireAvailable(rows, request.kind(), address);
        var organization = scope.organization();
        var app = organization == null
                ? IntegrationApp.offer(ProviderType.valueOf(request.kind()), address.value())
                : IntegrationApp.onServer(organization, scope.workspace(), store.server(request.kind(), address));
        app.setClientId(credential(request.clientId()));
        app.replaceClientSecret(credential(request.clientSecret()), secrets);
        if (declaration.signingSecret()) {
            app.configureSigning(credential(request.nativeAppId()), credential(request.signingSecret()), secrets);
        } else if (request.nativeAppId() != null || request.signingSecret() != null) {
            throw new InvalidInputException("This app does not use a signing secret or an app ID.");
        }
        app.setScopes(scopes(declaration, request.optionalScopes()));
        entities.persist(app);
        entities.flush();
        var registered = new Registered(app.getId(), request.kind(), address, true);
        return changed(scope, registered, app, "created");
    }

    private IntegrationAppDTO update(Scope scope, UUID id, UpdateAppDTO request) {
        var rows = beforeChange(scope);
        var row = require(rows, id);
        var declaration = provider(row.kind());
        var app = load(id);
        if (request.version() != app.getVersion())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The app changed. Reload the page and try again.");
        if (request.enabled() == null
                && request.clientSecret() == null
                && request.signingSecret() == null
                && request.optionalScopes() == null) throw new InvalidInputException("Choose what to change.");
        if (request.clientSecret() != null) app.replaceClientSecret(credential(request.clientSecret()), secrets);
        if (request.signingSecret() != null) {
            if (!declaration.signingSecret())
                throw new InvalidInputException("This app does not use a signing secret.");
            app.configureSigning(credential(app.getNativeAppId()), credential(request.signingSecret()), secrets);
        }
        if (request.optionalScopes() != null) app.setScopes(scopes(declaration, request.optionalScopes()));
        if (request.enabled() != null) {
            if (request.enabled() && !row.enabled()) {
                if (!declaration.servers().contains(row.server()))
                    throw new InvalidInputException("This server is no longer available.");
                requireAvailable(rows, row.kind(), row.server());
            }
            app.enable(request.enabled(), clock.instant());
        }
        entities.flush();
        return changed(
                scope,
                row,
                app,
                request.enabled() == null
                        ? "updated"
                        : Boolean.TRUE.equals(request.enabled()) ? "enabled" : "disabled");
    }

    private void remove(Scope scope, UUID id) {
        require(beforeChange(scope), id);
        store.lockForRemoval(id);
        var dependents = connections.dependents(id);
        if (dependents.connections() > 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Disconnect the connections that use this app first.");
        if (dependents.signIns() > 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Delete the sign-in methods that use this app first.");
        entities.remove(load(id));
        entities.flush();
        record(scope, id, "removed");
    }

    private IntegrationAppDTO changed(Scope scope, Registered row, IntegrationApp app, String operation) {
        record(scope, row.id(), operation);
        return view(scope, row, app);
    }

    private void record(Scope scope, UUID id, String operation) {
        if (!audit.event(AuthEvent.EventType.INTEGRATION_APP_CHANGED, AuthEvent.Result.SUCCESS)
                .actingAccount(CurrentAccount.requireId())
                .workspace(scope.workspace())
                .details("{\"appId\":\"" + id + "\",\"operation\":\"" + operation + "\"}")
                .recordNowInCurrentTransaction())
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the app change. Try again.");
    }
}
