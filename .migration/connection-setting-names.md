#### 🔴 Give the connection settings their new names

- **When:** before the window, after the upgrade
- **Action:** Run `sh hephaestus-keys.sh --rename-keys` of the target release before the upgrade, and `--remove-old-keys` after it. Rename the settings that you set outside the chart.

The settings of the provider connections have new names.
The new release does not start if a value is only under an old name, or if the old and the new name have different values.
The message names the settings and shows no value.
The Helm values do not change.
No role needs a stop for this entry.

**Before the upgrade**, with the running release untouched:

1. [Download and verify](https://docs.hephaestus.build/admin/kubernetes#create-the-secret) the release files of the target release.
2. Copy the keys of the release Secret. Add `--namespace` and `--secret` when your release does not use `hephaestus` and `hephaestus-app`.

   ```bash
   sh hephaestus-keys.sh --rename-keys
   ```

   The script prints one line for each key that it copied, or that every key has its new name. It restarts nothing.
3. If another tool writes the release Secret, such as External Secrets or Sealed Secrets, add the new names there with the same values, and keep the old ones.
4. If you set one of the names below outside the chart, rename it together with the upgrade.

Then upgrade.
Run the script before the first phase of a stopped upgrade.

**To go back** to the previous release, roll back as usual.
The old keys are still in the Secret, and the previous release reads only them.
It does not see a key that you added only under a new name.
Until you remove the old keys, do not rotate, change or remove a key from this table.
The new release refuses a key whose old and new names have different values.
If a secret leaks in this time, [Rotate a value](https://docs.hephaestus.build/admin/secret-custody#rotate-a-value) gives the first step.

**After the upgrade**, when the new release runs and you do not plan to go back:

```bash
sh hephaestus-keys.sh --remove-old-keys
```

If another tool writes the release Secret, remove the old names there too.
The previous release cannot start with the Secret after that.
To go back even then, first add each old key again with the value of its new name.

If you restore an older copy of the Secret later, run `--rename-keys` again.
[Keys with an old name](https://docs.hephaestus.build/admin/secret-custody#keys-with-an-old-name) describes both commands.

| Where | Before | After |
| --- | --- | --- |
| Secret key | `GH_APP_CLIENT_SECRET` | `GITHUB_APP_CLIENT_SECRET` |
| Secret key | `GH_APP_PRIVATE_KEY` | `GITHUB_APP_PRIVATE_KEY` |
| Secret key | `WEBHOOK_SECRET` | `GITHUB_WEBHOOK_SECRET` |
| Secret key | `WEBHOOK_PREVIOUS_SECRET` | `GITHUB_WEBHOOK_SECRET_PREVIOUS` |
| Secret key | `WEBHOOK_PREVIOUS_SECRET_UNTIL` | `GITHUB_WEBHOOK_SECRET_PREVIOUS_UNTIL` |
| Secret key | `GH_AUTH_TOKEN` | `GITHUB_CONTRIBUTORS_TOKEN` |
| Secret key | `HEPHAESTUS_INTEGRATION_SLACK_CLIENT_SECRET` | `SLACK_CLIENT_SECRET` |
| Secret key | `HEPHAESTUS_INTEGRATION_SLACK_SIGNING_SECRET` | `SLACK_SIGNING_SECRET` |
| Secret key | `HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET` | `SLACK_SIGNING_SECRET_PREVIOUS` |
| Secret key | `HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET_UNTIL` | `SLACK_SIGNING_SECRET_PREVIOUS_UNTIL` |
| Secret key | `WEBHOOK_ROUTING_SECRET` | `HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY` |
| Secret key | `WEBHOOK_ROUTING_PREVIOUS_SECRET` | `HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY_PREVIOUS` |
| Secret key | `HEPHAESTUS_INTEGRATION_OAUTH_STATE_SECRET` | `HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY` |
| Environment variable | `GH_APP_ID` | `GITHUB_APP_ID` |
| Environment variable | `GH_APP_INSTALLATION_URL` | `GITHUB_APP_INSTALLATION_URL` |
| Environment variable | `GH_APP_CLIENT_ID` | `GITHUB_APP_CLIENT_ID` |
| Environment variable | `GH_APP_PRIVATE_KEY_LOCATION` | `GITHUB_APP_PRIVATE_KEY_LOCATION` |
| Environment variable | `HEPHAESTUS_SYNC_GRAPHQL_TIMEOUT` | `GITHUB_SYNC_GRAPHQL_TIMEOUT` |
| Environment variable | `HEPHAESTUS_SYNC_EXTENDED_GRAPHQL_TIMEOUT` | `GITHUB_SYNC_EXTENDED_GRAPHQL_TIMEOUT` |
| Environment variable | `HEPHAESTUS_SYNC_PAGINATION_THROTTLE` | `GITHUB_SYNC_PAGINATION_THROTTLE` |
| Environment variable | `HEPHAESTUS_SYNC_INCREMENTAL_BUFFER` | `GITHUB_SYNC_INCREMENTAL_SYNC_BUFFER` |
| Environment variable | `HEPHAESTUS_SYNC_BACKFILL_TIMEOUT` | `GITHUB_SYNC_BACKFILL_GRAPHQL_TIMEOUT` |
| Environment variable | `HEPHAESTUS_SYNC_BACKFILL_PR_PAGE_SIZE` | `GITHUB_SYNC_BACKFILL_PR_PAGE_SIZE` |
| Environment variable | `WEBHOOK_TOKEN_ROTATION_THRESHOLD_DAYS` | `GITLAB_ACCESS_TOKEN_ROTATION_THRESHOLD_DAYS` |
| Environment variable | `WEBHOOK_TOKEN_ROTATION_VALIDITY_DAYS` | `GITLAB_ACCESS_TOKEN_ROTATION_VALIDITY_DAYS` |
| Environment variable | `HEPHAESTUS_RATE_LIMIT_GITLAB_PREFLIGHT_PERIOD` | `HEPHAESTUS_RATE_LIMIT_GITLAB_TOKEN_VALIDATION_PERIOD` |
| Environment variable | `HEPHAESTUS_RATE_LIMIT_GITLAB_PREFLIGHT_CAPACITY` | `HEPHAESTUS_RATE_LIMIT_GITLAB_TOKEN_VALIDATION_CAPACITY` |
| Environment variable | `HEPHAESTUS_INTEGRATION_SLACK_ENABLED` | `SLACK_ENABLED` |
| Environment variable | `HEPHAESTUS_INTEGRATION_SLACK_CLIENT_ID` | `SLACK_CLIENT_ID` |
| Environment variable | `HEPHAESTUS_INTEGRATION_SLACK_API_BASE` | `SLACK_API_BASE_URL` |
| Environment variable | `HEPHAESTUS_INTEGRATION_SLACK_CONVERSATION_INGEST_ENABLED` | `SLACK_CHANNEL_MESSAGES_ENABLED` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_ENABLED` | `OUTLINE_ENABLED` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_ALLOWED_ORIGINS` | `OUTLINE_ALLOWED_ORIGINS` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_SYNC_CRON` | `OUTLINE_SYNC_CRON` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_SYNC_EXPORT_BUDGET` | `OUTLINE_SYNC_EXPORT_BUDGET` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_SYNC_CATCH_UP_DELAY` | `OUTLINE_SYNC_CATCH_UP_DELAY` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_CACHE_MAX_SIZE_MB` | `OUTLINE_CACHE_MAX_SIZE_MB` |
| Environment variable | `HEPHAESTUS_INTEGRATION_OUTLINE_STALENESS` | `OUTLINE_REMOVED_DOCUMENT_RETENTION` |
| Environment variable | `HEPHAESTUS_INTEGRATION_CONSUMER_CLAIMERS` | `HEPHAESTUS_CONNECTIONS_INBOX_CONCURRENCY` |
| Environment variable | `HEPHAESTUS_INTEGRATION_CONSUMER_REPLAY_WINDOW` | `HEPHAESTUS_CONNECTIONS_INBOX_HANDLED_RETENTION` |
| Environment variable | `HEPHAESTUS_INTEGRATION_CONSUMER_DEAD_RETENTION` | `HEPHAESTUS_CONNECTIONS_INBOX_FAILED_EVENT_RETENTION` |
| Property | `hephaestus.webhook.secret` | `hephaestus.integration.github.webhook-secret` |
| Property | `hephaestus.webhook.previous-secret` | `hephaestus.integration.github.webhook-secret-previous` |
| Property | `hephaestus.webhook.previous-secret-until` | `hephaestus.integration.github.webhook-secret-previous-until` |
| Property | `hephaestus.webhook.token-rotation.threshold-days` | `hephaestus.integration.gitlab.access-token-rotation.threshold-days` |
| Property | `hephaestus.webhook.token-rotation.validity-days` | `hephaestus.integration.gitlab.access-token-rotation.validity-days` |
| Property | `hephaestus.webhook.routing.secret` | `hephaestus.connections.webhook.signing-key` |
| Property | `hephaestus.webhook.routing.previous-secret` | `hephaestus.connections.webhook.signing-key-previous` |
| Property | `hephaestus.webhook.http.max-payload-bytes` | `hephaestus.connections.webhook.max-payload-bytes` |
| Property | `hephaestus.integration.oauth-state.secret` | `hephaestus.connections.oauth-state.key` |
| Property | `hephaestus.integration.oauth-state.ttl` | `hephaestus.connections.oauth-state.ttl` |
| Property | `hephaestus.integration.oauth-state.nonce-retention` | `hephaestus.connections.oauth-state.nonce-retention` |
| Property | `hephaestus.integration.oauth.success-redirect` | `hephaestus.connections.oauth.success-redirect` |
| Property | `hephaestus.integration.oauth.failure-redirect` | `hephaestus.connections.oauth.failure-redirect` |
| Property | `hephaestus.integration.consumer.claimers` | `hephaestus.connections.inbox.concurrency` |
| Property | `hephaestus.integration.consumer.replay-window` | `hephaestus.connections.inbox.handled-retention` |
| Property | `hephaestus.integration.consumer.dead-retention` | `hephaestus.connections.inbox.failed-event-retention` |
| Property | `hephaestus.integration.consumer.handler-timeout` | `hephaestus.connections.inbox.handler-timeout` |
| Property | `hephaestus.integration.consumer.poison.max-attempts` | `hephaestus.connections.inbox.retry.max-attempts` |
| Property | `hephaestus.integration.consumer.poison.base-delay` | `hephaestus.connections.inbox.retry.base-delay` |
| Property | `hephaestus.integration.consumer.poison.max-delay` | `hephaestus.connections.inbox.retry.max-delay` |
| Property | `hephaestus.integration.consumer.poison.transient-window` | `hephaestus.connections.inbox.retry.transient-window` |
| Property | `hephaestus.integration.slack.previous-signing-secret` | `hephaestus.integration.slack.signing-secret-previous` |
| Property | `hephaestus.integration.slack.previous-signing-secret-until` | `hephaestus.integration.slack.signing-secret-previous-until` |
| Property | `hephaestus.integration.slack.api-base` | `hephaestus.integration.slack.api-base-url` |
| Property | `hephaestus.integration.slack.conversation-ingest.enabled` | `hephaestus.integration.slack.channel-messages.enabled` |
| Property | `hephaestus.sync.slack.cron` | `hephaestus.integration.slack.sync.cron` |
| Property | `hephaestus.sync.slack.history-request-budget` | `hephaestus.integration.slack.sync.history-request-budget` |
| Property | `hephaestus.sync.slack.history-page-limit` | `hephaestus.integration.slack.sync.history-page-limit` |
| Property | `hephaestus.sync.slack.history-request-interval` | `hephaestus.integration.slack.sync.history-request-interval` |
| Property | `hephaestus.sync.slack.replies-enabled` | `hephaestus.integration.slack.sync.replies-enabled` |
| Property | `hephaestus.sync.slack.replies-request-budget` | `hephaestus.integration.slack.sync.replies-request-budget` |
| Property | `hephaestus.sync.slack.metadata-enabled` | `hephaestus.integration.slack.sync.metadata-enabled` |
| Property | `hephaestus.sync.slack.reconcile-request-budget` | `hephaestus.integration.slack.sync.reconcile-request-budget` |
| Property | `hephaestus.integration.outline.staleness` | `hephaestus.integration.outline.removed-document-retention` |
| Property | `hephaestus.contributors.github.auth-token` | `hephaestus.contributors.github.token` |
| Property | `hephaestus.auth.rate-limit.gitlab-preflight.capacity` | `hephaestus.auth.rate-limit.gitlab-token-validation.capacity` |
| Property | `hephaestus.auth.rate-limit.gitlab-preflight.period` | `hephaestus.auth.rate-limit.gitlab-token-validation.period` |
| Metric label | `auth_ratelimit_blocked_total{bucket="gitlab-preflight"}` | `auth_ratelimit_blocked_total{bucket="gitlab-token-validation"}` |
