import { useQuery } from "@tanstack/react-query";
import { listModelAssignmentsOptions } from "@/api/@tanstack/react-query.gen";
import { reviewModelServes } from "@/domain/reviews/review-readiness";

import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";

import { connectionName } from "@/areas/context/connections/admin/integrations/connection-name";
import { WorkspaceSlackConnection } from "@/areas/context/connections/admin/integrations/WorkspaceSlackConnection";
import { useSlackIntegration } from "@/areas/context/connections/hooks/use-slack-integration";
import { toolSource } from "@/domain/integrations/tools";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { ConversationSetup } from "./-ConversationSetup";
import { MissingConnection } from "./-MissingConnection";
import type { ConnectionLevelProps } from "./-RepositoryConnection";

function useReviewModel(workspaceSlug: string, enabled: boolean) {
	const models = useQuery({ ...listModelAssignmentsOptions({ path: { workspaceSlug } }), enabled });
	if (models.isError) {
		return "unknown";
	}
	if (models.isPending) {
		return "loading";
	}
	return reviewModelServes(models.data) ? "ready" : "missing";
}

export function SlackConnection({
	workspaceSlug: slug,
	connectionId,
	kind,
	header,
}: ConnectionLevelProps) {
	const slack = useSlackIntegration(slug, { connectionId });
	const { channels, hasConnection } = slack;
	const reviewModel = useReviewModel(slug, channels.activating != null);
	const cleanupId = slack.cleanupConnectionId ?? connectionId;
	const ready = !slack.isLoading && !slack.loadError;
	// A failed refresh that kept the connection leaves its management, and the drafts and pending
	// requests open in it, mounted beside the failure.
	const manageable = ready || slack.connectionRetained;
	const app = slack.connectionSettingsProps;
	const notEnabled = app.state === "not-enabled";
	let state: RetainedReadState = slack.loadFailure ?? { status: "ready" };
	if (slack.isLoading) {
		state = { status: "loading" };
	} else if (slack.loadFailure && slack.connectionRetained) {
		state = { status: "ready", refreshFailure: slack.loadFailure };
	}

	if (slack.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={connectionId} header={header} />;
	}

	return (
		<WorkspaceSlackConnection
			level={header}
			tool={toolSource(kind)}
			account={slack.entry?.connectionId !== undefined && connectionName(slack.entry.reference)}
			state={state}
			notice={
				ready && hasConnection && slack.entry
					? { problem: slack.problem, entry: slack.entry, notEnabled }
					: undefined
			}
			status={
				ready && hasConnection && slack.entry?.noActionReason !== "APP_UNAVAILABLE"
					? { label: toolSource(kind).name, notEnabled, ...slack.syncStatusHeaderProps }
					: undefined
			}
			app={manageable ? app : undefined}
			channels={manageable && channels.enabled ? { ...channels, reviewModel } : undefined}
			excludedSenders={manageable ? slack.optOutsProps : undefined}
			conversations={
				manageable &&
				channels.enabled &&
				slack.entry?.connectionId !== undefined && (
					<ConversationSetup
						key={slack.entry.connectionId}
						workspaceSlug={slug}
						connectionId={slack.entry.connectionId}
						integration="Slack"
					/>
				)
			}
			history={hasConnection ? slack.jobHistoryProps : undefined}
			cleanup={
				typeof cleanupId === "number" && (
					<WorkspaceProviderResourceCleanups
						key={`${slug}/${cleanupId}`}
						workspaceSlug={slug}
						connectionId={cleanupId}
					/>
				)
			}
		/>
	);
}
