package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistration;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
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
import org.springframework.jdbc.core.simple.JdbcClient;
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
    private final JdbcClient jdbc;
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

    private record Registered(UUID id, String kind, String serverUrl, boolean enabled) {}

    private List<Registered> registered(Scope scope) {
        // A login provider owns its credentials. Its administrator changes them on the sign-in page.
        return jdbc
                .sql("""
            SELECT a.id,coalesce(a.type,s.type) AS kind,coalesce(a.server_url,s.server_url) AS server_url,
                   a.disabled_at IS NULL AS enabled
            FROM integration_app a
            LEFT JOIN integration_server s ON s.id=a.server_id AND s.organization_id=a.organization_id
            WHERE a.organization_id IS NOT DISTINCT FROM CAST(:organization AS bigint)
              AND a.workspace_id IS NOT DISTINCT FROM CAST(:workspace AS bigint)
              AND NOT EXISTS (SELECT FROM login_provider p WHERE p.app_id=a.id)
            ORDER BY kind,server_url,a.id
            """)
                .param("organization", scope.organization())
                .param("workspace", scope.workspace())
                .query(Registered.class)
                .list()
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private AppRegistrationsDTO list(Scope scope) {
        var declarations = providers.stream()
                .map(p -> new AppProviderDTO(
                        p.kind().name(),
                        sorted(p.serverUrls()),
                        sorted(p.scopes()),
                        sorted(p.optionalScopes()),
                        p.signingSecret()))
                .sorted(Comparator.comparing(AppProviderDTO::kind))
                .toList();
        return new AppRegistrationsDTO(
                declarations,
                registered(scope).stream()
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
        List<AppConnectionDTO> affected = scope.organization() == null
                ? List.of()
                : jdbc
                        .sql("""
             SELECT c.workspace_id,c.id AS connection_id FROM connection c
             JOIN workspace w ON w.id=c.workspace_id
             WHERE c.app_id=:app AND w.organization_id=current_organization() AND c.state='ACTIVE'
               AND (CAST(:workspace AS bigint) IS NULL OR c.workspace_id=:workspace)
             ORDER BY c.workspace_id,c.id
             """)
                        .param("app", row.id())
                        .param("workspace", scope.workspace())
                        .query(AppConnectionDTO.class)
                        .list()
                        .stream()
                        .map(Objects::requireNonNull)
                        .toList();
        long count = scope.organization() == null
                ? jdbc.sql("SELECT public.app_connection_count(?)")
                        .param(row.id())
                        .query(Long.class)
                        .single()
                : affected.size();
        return new IntegrationAppDTO(
                app.getId(),
                row.kind(),
                row.serverUrl(),
                app.getClientId(),
                app.getNativeAppId(),
                app.getClientSecretSetAt(),
                app.getSigningSecretSetAt(),
                app.getDisabledAt() == null,
                app.getVersion(),
                count,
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
        // Serialize enabling and creating apps, including the first one when no app row exists yet.
        jdbc.sql("SELECT id FROM organization WHERE id=current_organization() FOR UPDATE")
                .query(Long.class)
                .single();
        return registered(scope);
    }

    private static void requireAvailable(List<Registered> rows, String kind, String url) {
        if (rows.stream()
                .anyMatch(r ->
                        r.enabled() && r.kind().equals(kind) && r.serverUrl().equals(url)))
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
        if (!declaration.serverUrls().contains(request.serverUrl()))
            throw new InvalidInputException("Choose a server that this instance allows.");
        var rows = beforeChange(scope);
        requireAvailable(rows, request.kind(), request.serverUrl());
        var organization = scope.organization();
        var app = organization == null
                ? IntegrationApp.offer(ProviderType.valueOf(request.kind()), request.serverUrl())
                : IntegrationApp.onServer(
                        organization, scope.workspace(), server(scope, request.kind(), request.serverUrl()));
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
        var registered = new Registered(app.getId(), request.kind(), request.serverUrl(), true);
        return changed(scope, registered, app, "created");
    }

    private long server(Scope scope, String kind, String url) {
        var existing = jdbc.sql("""
            SELECT id FROM integration_server WHERE organization_id=current_organization() AND type=:kind AND server_url=:url
            AND (workspace_id IS NULL OR workspace_id=:workspace) ORDER BY workspace_id NULLS FIRST LIMIT 1
            """)
                .param("kind", kind)
                .param("url", url)
                .param("workspace", scope.workspace())
                .query(Long.class)
                .optional();
        if (existing.isPresent()) return existing.orElseThrow();
        return jdbc.sql("""
            INSERT INTO integration_server(organization_id,workspace_id,type,server_url,outline_origin)
            VALUES(current_organization(),?,?,?,?) RETURNING id
            """)
                .param(scope.workspace())
                .param(kind)
                .param(url)
                .param(IdentityProvider.outlineOrigin(kind, url))
                .query(Long.class)
                .single();
    }

    private IntegrationAppDTO update(Scope scope, UUID id, UpdateAppDTO request) {
        var rows = beforeChange(scope);
        var row = rows.stream()
                .filter(r -> r.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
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
                if (!declaration.serverUrls().contains(row.serverUrl()))
                    throw new InvalidInputException("This server is no longer available.");
                requireAvailable(rows, row.kind(), row.serverUrl());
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

    private IntegrationAppDTO changed(Scope scope, Registered row, IntegrationApp app, String operation) {
        if (!audit.event(AuthEvent.EventType.INTEGRATION_APP_CHANGED, AuthEvent.Result.SUCCESS)
                .actingAccount(CurrentAccount.requireId())
                .workspace(scope.workspace())
                .details("{\"appId\":\"" + row.id() + "\",\"operation\":\"" + operation + "\"}")
                .recordNowInCurrentTransaction())
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the app change. Try again.");
        return view(scope, row, app);
    }
}
