package de.tum.cit.aet.hephaestus.connections.integrations.github.webhook;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.JpaRepository;

@WorkspaceAgnostic("Webhook deliveries belong to the instance's GitHub App, not to a workspace")
public interface GitHubWebhookRedeliveryPositionRepository
        extends JpaRepository<GitHubWebhookRedeliveryPosition, Long> {}
