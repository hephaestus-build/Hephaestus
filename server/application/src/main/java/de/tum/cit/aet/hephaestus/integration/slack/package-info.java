/** Slack connections, consent, messages and review capture. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · Slack",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            // The Slack surface asks the conversation admission (ConversationAdmission) before it writes a question,
            // and its projector reports what reached the developer (ConversationTurnCompletion).
            "mentor::conversation-turn",
            // Shared core infra: @WorkspaceAgnostic on the inbound Slack-events controller (this path resolves the
            // workspace from the payload's team_id, not the URL).
            "core",
            // Hephaestus's Slack posts are outbox actions.
            "core::action",
            "accounts::auth-reference",
            // SlackConversationIdentityResolver resolves a Slack (team, user) to the workspace developer login through
            // the
            // auth SPI ports only (GitProviderRegistry + AccountIdentityQuery + AccountMembershipQuery) —
            // never core.auth domain types.
            "accounts::auth-spi",
            "core::auth-spi",
            // The grant of ADR 0161 is written under the authority guards that the mentor's capture holds.
            "core::authority-spi",
            // A paused or revoked channel tells running Hephaestus turns that their context changed.
            "core::event",
            // SlackChannelConsentService throws the shared EntityNotFoundException (→ 404) for an unknown /
            // cross-workspace channel.
            "core::exception",
            "core::logging",
            "core::person-data",
            // Runtime-role gate (@ConditionalOnServerRole) on the Slack beans that run only in the server role.
            "core::runtime",
            "core::security",
            "core::web",
            "work::evidence",
            "work::evidence-capture",
            "work::chat-item",
            "integration.core",
            "integration.core::consumer",
            "connections::events",
            "integration.core::framework",
            "integration.core::handler",
            "work::items",
            "connections::spi",
            "integration.core::spi",
            "work::spi",
            "workspaces::integration-core-spi",
            "mentor::spi",
            // Hephaestus's Slack surface writes questions, edits, deletions, stops and votes into the developer's
            // conversation ledger, projects Slack turns into the DM, and erases Slack-written entries on a disconnect,
            // an uninstall or a revoked token.
            "mentor::conversation",
            // SlackIngestService.eraseChannel completes the GDPR Art. 17 erasure of the results and feedback derived
            // from chat.conversation_thread items through the practices-owned ConversationFeedbackErasure port
            // (one-way edge, no cycle). The App Home and the DM ingress ask ConversationReadinessQuery whether
            // Hephaestus is ready.
            "mentor::practices-spi",
            "reviews::spi",
            // SlackChannelAdminController uses RequireAtLeastWorkspaceAdmin (authorization) and
            // resolves the workspace via @WorkspaceScopedController / WorkspaceContext (context).
            "workspaces::authorization",
            "workspaces::context",
            // SlackWorkspacePurgeAdapter implements the WorkspacePurgeContributor SPI so a workspace
            // PURGE cascades into a bulk delete of every Slack-owned table.
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.slack;
