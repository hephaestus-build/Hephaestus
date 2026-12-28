import { Link } from "@tanstack/react-router";

import type {
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	IntegrationKind,
} from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import type { PanelState } from "@/lib/panel-state";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

import { connectionProblemCopy, repairLinkLabel } from "./connection-problem-copy";
import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";

export interface ConnectionSnapshot {
	entry: IntegrationCatalogEntry;
	sync?: PanelState<{ statusRead: ConnectionSyncStatus }>;
}

export function connectionNeedsAttention({ entry, sync }: ConnectionSnapshot) {
	const health = sync?.status === "ready" ? sync.statusRead.health : undefined;
	return entry.problem !== undefined || health === "DEGRADED" || health === "FAILED";
}

export function WorkspaceConnectionSnapshot({
	workspaceSlug,
	view,
	noticeTools,
}: {
	workspaceSlug: string;
	view: PanelState<{ connections: readonly ConnectionSnapshot[] }>;
	noticeTools?: readonly IntegrationKind[];
}) {
	const integrations = workspaceAdminEntries({ workspaceSlug, isOwner: false })
		.flatMap(({ pages }) => pages)
		.find(({ id }) => id === "integrations")?.link;
	return (
		<Section
			id="workspace-integrations"
			title="Integrations"
			actions={
				<Button size="sm" variant="outline" render={<Link {...integrations} />}>
					Open integrations
				</Button>
			}
		>
			{view.status === "loading" && (
				<div role="status" aria-busy="true">
					<Skeleton className="h-24 w-full" />
					<span className="sr-only">Loading integrations</span>
				</div>
			)}
			{view.status === "error" && (
				<QueryErrorAlert
					title="We could not load integrations"
					error={view.error}
					onRetry={view.onRetry}
					pending={view.pending}
				/>
			)}
			{view.status === "ready" &&
				(view.connections.length === 0 ? (
					<p className="text-sm text-muted-foreground">No integrations are available.</p>
				) : (
					<ItemGroup variant="outline" render={<ul />}>
						{view.connections.map(({ entry, sync }) => {
							const detail = definitionFor(DETAIL_ROUTE, entry.kind, undefined);
							const status = sync?.status === "ready" ? sync.statusRead : undefined;
							const problem =
								entry.problem &&
								connectionProblemCopy(
									entry.problem,
									entry.kind,
									entry.displayName,
									entry.noActionReason === "NOT_ENABLED",
								);
							const syncHealth = status?.activeJob == null ? status?.health : "SYNCING";
							const eventsOnly =
								status?.backfillSupported === false &&
								status.lastEventProcessedAt !== undefined &&
								status.lastSuccessfulSyncAt === undefined;
							const health = problem === undefined ? syncHealth : "DEGRADED";
							const repair = repairLinkLabel(entry.problem, entry.kind, entry.displayName);
							return (
								<Item render={<li />} variant="row" key={entry.kind}>
									<ItemContent>
										<ItemTitle>{entry.displayName}</ItemTitle>
										{problem && noticeTools?.includes(entry.kind) !== true && (
											<ItemDescription>{problem.title}</ItemDescription>
										)}
										{status?.lastSuccessfulSyncAt && (
											<ItemDescription>
												Last synced <RelativeTime value={status.lastSuccessfulSyncAt} />
											</ItemDescription>
										)}
										{status?.lastSuccessfulSyncAt === undefined && status?.lastEventProcessedAt && (
											<ItemDescription>
												Last event <RelativeTime value={status.lastEventProcessedAt} />
											</ItemDescription>
										)}
										{status !== undefined &&
											status.lastSuccessfulSyncAt === undefined &&
											status.lastEventProcessedAt === undefined && (
												<ItemDescription>No successful sync recorded</ItemDescription>
											)}
										{sync === undefined && entry.connectionState === "ACTIVE" && (
											<ItemDescription>Sync status unknown</ItemDescription>
										)}
										{sync === undefined &&
											entry.connectionState !== "ACTIVE" &&
											entry.problem == null && <ItemDescription>Not connected</ItemDescription>}
										{sync?.status === "loading" && (
											<ItemDescription>Checking sync status</ItemDescription>
										)}
										{sync?.status === "error" && (
											<QueryErrorAlert
												title="We could not check sync status"
												error={sync.error}
												onRetry={sync.onRetry}
												pending={sync.pending}
											/>
										)}
									</ItemContent>
									<ItemActions className="flex-wrap justify-end">
										{health !== undefined && !(eventsOnly && health === "HEALTHY") && (
											<WorkspaceConnectionHealthBadge
												health={health}
												synced={status?.lastSuccessfulSyncAt != null}
											/>
										)}
										<Button
											size="sm"
											variant="ghost"
											render={
												detail === undefined ? (
													<Link {...integrations} />
												) : (
													<Link to={detail} params={{ workspaceSlug }} />
												)
											}
										>
											{repair ?? `Open ${entry.displayName}`}
										</Button>
									</ItemActions>
								</Item>
							);
						})}
					</ItemGroup>
				))}
		</Section>
	);
}
