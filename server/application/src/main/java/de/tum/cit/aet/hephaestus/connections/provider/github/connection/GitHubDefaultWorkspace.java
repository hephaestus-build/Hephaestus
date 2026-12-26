package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceProvisioningService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@Order(1)
@RequiredArgsConstructor
public class GitHubDefaultWorkspace implements WorkspaceProvisioningHook {
    private final Settings settings;
    private final WorkspaceProvisioningService workspaces;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void reconcile() {
        if (!settings.initDefault()) return;
        String login = Objects.requireNonNull(settings.defaults().login()).trim();
        String token = Objects.requireNonNull(settings.defaults().token());
        workspaces.startFirst(kind(), login, token, settings.defaults().repositoriesToMonitor());
    }

    @ConfigurationProperties(prefix = "hephaestus.workspace")
    public record Settings(
            @DefaultValue("false") boolean initDefault,
            @Name("default") @DefaultValue Account defaults) {
        public Settings {
            if (initDefault) {
                if (defaults.login() == null || defaults.login().isBlank()) {
                    throw new IllegalStateException(
                            "hephaestus.workspace.default.login must not be blank when init-default is true");
                }
                if (defaults.token() == null || defaults.token().isBlank()) {
                    throw new IllegalStateException(
                            "hephaestus.workspace.default.token must not be blank when init-default is true");
                }
            }
        }
    }

    public record Account(@Nullable String login, @Nullable String token, List<String> repositoriesToMonitor) {
        public Account {
            if (repositoriesToMonitor == null) repositoriesToMonitor = List.of();
        }

        @Override
        public String toString() {
            return "Account[login=" + login + ", token=***]";
        }
    }
}
