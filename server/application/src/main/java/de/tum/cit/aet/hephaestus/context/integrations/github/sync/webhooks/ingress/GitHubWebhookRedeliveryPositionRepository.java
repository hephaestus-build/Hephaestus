package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Webhook deliveries belong to the instance's GitHub App, not to a workspace")
@Transactional(readOnly = true)
public interface GitHubWebhookRedeliveryPositionRepository
        extends JpaRepository<GitHubWebhookRedeliveryPosition, Long> {}
