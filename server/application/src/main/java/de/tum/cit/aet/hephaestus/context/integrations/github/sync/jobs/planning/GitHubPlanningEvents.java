package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubEventType;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;

/** Preview payloads are hints. Only an authorized provider read changes the workspace. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class GitHubPlanningEvents {
    @Bean
    EventHandler discussionEvent(GitHubPlanningSync sync) {
        return handler(sync, GitHubEventType.DISCUSSION, true);
    }

    @Bean
    EventHandler discussionCommentEvent(GitHubPlanningSync sync) {
        return handler(sync, GitHubEventType.DISCUSSION_COMMENT, true);
    }

    @Bean
    EventHandler projectEvent(GitHubPlanningSync sync) {
        return handler(sync, GitHubEventType.PROJECTS_V2, false);
    }

    @Bean
    EventHandler projectItemEvent(GitHubPlanningSync sync) {
        return handler(sync, GitHubEventType.PROJECTS_V2_ITEM, false);
    }

    @Bean
    EventHandler projectStatusEvent(GitHubPlanningSync sync) {
        return handler(sync, GitHubEventType.PROJECTS_V2_STATUS_UPDATE, false);
    }

    private static EventHandler handler(GitHubPlanningSync sync, GitHubEventType type, boolean discussion) {
        return new WorkEventHandling<JsonNode>() {
            @Override
            public String tool() {
                return "github";
            }

            @Override
            public String eventName() {
                return (discussion ? "repository." : "organization.") + type.getValue();
            }

            @Override
            protected Class<JsonNode> payloadType() {
                return JsonNode.class;
            }

            @Override
            protected void handlePayload(Event delivery, JsonNode payload, EventSteps steps) {
                if (delivery.workspaceId() == null || delivery.connectionId() == null) return;
                long repository = payload.path("repository").path("id").asLong(-1);
                if (discussion
                        && (repository <= 0 || !payload.path("discussion").isObject())) return;
                if (!discussion && !payload.path(type.getValue()).isObject()) return;
                sync.event(delivery.workspaceId(), delivery.connectionId(), discussion ? repository : 0, steps);
            }
        };
    }
}
