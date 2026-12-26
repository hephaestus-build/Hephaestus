package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceProvisioningService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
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
@Order(2)
@RequiredArgsConstructor
public class GitLabDefaultWorkspace implements WorkspaceProvisioningHook {
    private final Settings settings;
    private final WorkspaceProvisioningService workspaces;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public void reconcile() {
        if (!settings.initGitlabDefault()) return;
        String login = Objects.requireNonNull(settings.gitlabDefault().login()).trim();
        String token = Objects.requireNonNull(settings.gitlabDefault().token());
        workspaces.startGroup(kind(), login, token, settings.gitlabDefault().serverUrl());
    }

    @ConfigurationProperties(prefix = "hephaestus.workspace")
    public record Settings(
            @DefaultValue("false") boolean initGitlabDefault,
            @Name("gitlab-default") @DefaultValue Account gitlabDefault) {
        public Settings {
            if (initGitlabDefault) {
                if (gitlabDefault.login() == null || gitlabDefault.login().isBlank()) {
                    throw new IllegalStateException(
                            "hephaestus.workspace.gitlab-default.login must not be blank when init-gitlab-default is true");
                }
                if (gitlabDefault.token() == null || gitlabDefault.token().isBlank()) {
                    throw new IllegalStateException(
                            "hephaestus.workspace.gitlab-default.token must not be blank when init-gitlab-default is true");
                }
            }
        }
    }

    public record Account(
            @Nullable String login,
            @Nullable String token,
            @Nullable String serverUrl) {
        @Override
        public String toString() {
            return "Account[login=" + login + ", token=***]";
        }
    }
}
