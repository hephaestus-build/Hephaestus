import { Link } from "@tanstack/react-router";
import type { ComponentProps, ReactElement } from "react";
import { fn } from "storybook/test";

import type { ConnectionDetail, ConnectionSyncStatus, SyncJob } from "@/api/types.gen";
import type { LevelHeaderProps } from "@/components/patterns/details/drawer/LevelHeader";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { toolSource } from "@/integrations/tools";
import { exampleReference } from "@/stories/integrations/test-data";
import { InLevelStack } from "@/stories/level-stack";
import {
	daysAfter,
	daysBefore,
	hoursBefore,
	minutesAfter,
	minutesBefore,
	secondsAfter,
} from "@/stories/story-clock";

import { ConnectionReviews } from "./ConnectionReviews";
import { DISCONNECT_EFFECTS, exampleDisconnectTarget } from "./disconnect-fixtures";
import { WorkspaceConnectionList } from "./WorkspaceConnectionList";
import type { WorkspaceRepositoryDisconnect } from "./WorkspaceRepositoryDisconnect";
import { WorkspaceRepositoryTokenSettings } from "./WorkspaceRepositoryTokenSettings";
import type { WorkspaceSyncHistory } from "./WorkspaceSyncHistory";
import type { WorkspaceSyncStatusHeader } from "./WorkspaceSyncStatusHeader";

/** The id of the connection that every level story opens. */
export const LEVEL_CONNECTION_ID = 7;

/** One tool with one connection, as the level stories show it behind the level and in it. */
export function levelTool(
	kind: string,
	account: string,
	scope: { one: string; many: string },
	changes: Partial<ConnectionDetail> = {},
) {
	const reference = exampleReference({
		provider: kind,
		kind: "tool",
		id: String(LEVEL_CONNECTION_ID),
		title: account,
	});
	const connection: ConnectionDetail = {
		id: LEVEL_CONNECTION_ID,
		kind,
		family: "SCM",
		reference,
		displayName: toolSource(kind).name,
		state: "ACTIVE",
		nextAction: "SYNC",
		managedAtProvider: false,
		credentialsStored: true,
		etag: '"3"',
		createdAt: daysBefore(30),
		updatedAt: daysBefore(1),
		progress: {
			included: { total: 4, errored: 0, pending: 0, stale: 0 },
			lastSuccessfulSyncAt: minutesBefore(4),
		},
		...changes,
	};
	return { ...toolSource(kind), kind, scope, connection, reference };
}

/** The Integrations page with the connection of the story, which stays in view beside the level. */
function IntegrationsBehind({ tool }: { tool: ReturnType<typeof levelTool> }) {
	return (
		<PageLayout>
			<PageHeader title="Integrations" />
			<WorkspaceConnectionList
				tools={[
					{
						kind: tool.kind,
						name: tool.name,
						mark: tool.mark,
						scope: tool.scope,
						connections: [
							{
								connection: tool.connection,
								link: (
									<Link
										to="."
										search={{ detail: [`connection:${LEVEL_CONNECTION_ID}`] }}
										resetScroll={false}
									/>
								),
							},
						],
					},
				]}
			/>
		</PageLayout>
	);
}

/** A level in the drawer stack over Integrations, as the route mounts it. */
export function OverIntegrations({
	tool,
	level,
	children,
}: {
	tool: ReturnType<typeof levelTool>;
	level: Pick<LevelHeaderProps, "path">;
	children: (level: Pick<LevelHeaderProps, "nested" | "path">) => ReactElement;
}) {
	return (
		<>
			<IntegrationsBehind tool={tool} />
			<InLevelStack
				entry={{ kind: "connection", id: String(LEVEL_CONNECTION_ID) }}
				path={level.path}
			>
				{children}
			</InLevelStack>
		</>
	);
}

export const levelPath = () => ({ behind: [{ depth: 0, label: "Integrations" }], onClose: fn() });

export function syncStatus(
	tool: ReturnType<typeof levelTool>,
	changes: Partial<ConnectionSyncStatus> = {},
): ConnectionSyncStatus {
	return {
		connectionId: LEVEL_CONNECTION_ID,
		connectionState: "ACTIVE",
		kind: tool.kind,
		reference: tool.reference,
		health: "HEALTHY",
		resourceCounts: { total: 4, errored: 0, pending: 0, stale: 0 },
		backfillSupported: true,
		freshness: "FRESH",
		lastSuccessfulSyncAt: minutesBefore(4),
		nextScheduledSyncAt: minutesAfter(56),
		lastEventProcessedAt: minutesBefore(1),
		webhookRegistered: true,
		rateLimit: {
			limit: 5000,
			remaining: 4812,
			resetAt: minutesAfter(40),
			observedAt: minutesBefore(2),
		},
		...changes,
	};
}

/** The status of a connection that syncs, with the buttons that the server offers for it. */
export function statusProps(
	tool: ReturnType<typeof levelTool>,
	changes: Partial<ConnectionSyncStatus> = {},
): ComponentProps<typeof WorkspaceSyncStatusHeader> {
	return {
		label: tool.name,
		entry: {
			kind: tool.kind,
			connectionId: LEVEL_CONNECTION_ID,
			connectionState: "ACTIVE",
			reference: tool.reference,
			scope: tool.scope,
		},
		state: { status: "ready" },
		status: syncStatus(tool, changes),
		isConnectionActive: true,
		nextAction: "SYNC",
		onSync: fn(),
		onBackfill: fn(),
		onCancel: fn(),
	};
}

export const firstImport: SyncJob = {
	id: 1,
	type: "INITIAL",
	trigger: "SYSTEM",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: minutesBefore(2),
	startedAt: minutesBefore(2),
	itemsProcessed: 1,
	itemsTotal: 4,
};

const finishedImport: SyncJob = {
	...firstImport,
	status: "SUCCEEDED",
	createdAt: hoursBefore(26),
	startedAt: hoursBefore(26),
	finishedAt: secondsAfter(hoursBefore(26), 540),
	itemsProcessed: 4,
};

const scheduled: SyncJob = {
	id: 2,
	type: "RECONCILIATION",
	trigger: "SCHEDULED",
	status: "SUCCEEDED",
	cancelRequested: false,
	createdAt: hoursBefore(1),
	startedAt: hoursBefore(1),
	finishedAt: secondsAfter(hoursBefore(1), 42),
	itemsProcessed: 4,
	itemsTotal: 4,
};

export function historyProps(
	jobs: SyncJob[] = [scheduled, finishedImport],
): ComponentProps<typeof WorkspaceSyncHistory> {
	return { state: { status: "ready" }, jobs };
}

/** The permission to comment, with the last change that Hephaestus saw. */
export function levelReviews(
	source: "GitHub" | "GitLab",
	changes: Partial<ComponentProps<typeof ConnectionReviews>> = {},
) {
	return (
		<ConnectionReviews
			source={source}
			reading="ready"
			permission={{ status: "ready", reviewsEnabled: true, enabled: true }}
			latest={{
				status: "ready",
				change: {
					title: "Retry the export when the queue is full",
					url: "https://example.com/acme/api/42",
					seenAt: minutesBefore(4),
					status: "COMPLETE",
				},
			}}
			onChange={fn()}
			{...changes}
		/>
	);
}

/** A token that the tool accepts. */
export function levelToken(
	tool: ReturnType<typeof levelTool>,
	changes: Partial<ComponentProps<typeof WorkspaceRepositoryTokenSettings>> = {},
) {
	return (
		<WorkspaceRepositoryTokenSettings
			entry={{
				kind: tool.kind,
				displayName: tool.name,
				nextAction: "SYNC",
				reference: tool.reference,
			}}
			pending={false}
			error={null}
			tokenExpiresAt={daysAfter(120)}
			tokenExpiryCheckedAt={minutesBefore(30)}
			onSave={fn(async () => true)}
			{...changes}
		/>
	);
}

export function disconnectProps(
	tool: ReturnType<typeof levelTool>,
	as: ComponentProps<typeof WorkspaceRepositoryDisconnect>["tool"],
): ComponentProps<typeof WorkspaceRepositoryDisconnect> {
	return {
		tool: as,
		target: exampleDisconnectTarget(tool.kind, tool.name),
		disconnectEffects: DISCONNECT_EFFECTS[as],
		onDisconnect: fn(),
		pending: false,
	};
}
