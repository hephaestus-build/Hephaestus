import { Link } from "@tanstack/react-router";
import { ChevronRight } from "lucide-react";
import { InlineLink } from "@/components/ui/inline-link";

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
	const entries = workspaceAdminEntries({ workspaceSlug, isOwner: false }).flatMap(
		({ pages }) => pages,
	);
	const settings = entries.find(({ id }) => id === "workspace-settings")?.link;
	const integrations = entries.find(({ id }) => id === "integrations")?.link;
	return (
		<Section
			id="workspace-integrations"
			title={
				<InlineLink
					tone="inherit"
					className="inline-flex items-center"
					render={<Link {...integrations} />}
				>
					Integrations <ChevronRight className="ml-1 size-4 text-muted-foreground" aria-hidden />
				</InlineLink>
			}
			actions={
				<Button size="sm" variant="ghost" render={<Link {...settings} hash="connection-notices" />}>
					Connection notices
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
							const health = problem === undefined ? visibleHealth(status) : undefined;
							const link =
								detail === undefined ? (
									<Link {...integrations} />
								) : (
									<Link to={detail} params={{ workspaceSlug }} />
								);
							const repair = repairLinkLabel(entry.problem, entry.kind, entry.displayName);
							const separateAction = sync?.status === "error" || repair !== undefined;
							return (
								<li key={entry.kind}>
									<Item render={separateAction ? undefined : link} variant="row">
										<ItemContent>
											<ItemTitle>{entry.displayName}</ItemTitle>
											{problem && noticeTools?.includes(entry.kind) !== true && (
												<ItemDescription>{problem.title}</ItemDescription>
											)}
											{status?.lastSuccessfulSyncAt && (
												<ItemDescription>
													Last synced{" "}
													<RelativeTime tooltip={false} value={status.lastSuccessfulSyncAt} />
												</ItemDescription>
											)}
											{status?.lastSuccessfulSyncAt === undefined &&
												status?.lastEventProcessedAt && (
													<ItemDescription>
														Last event{" "}
														<RelativeTime tooltip={false} value={status.lastEventProcessedAt} />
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
											{health !== undefined && (
												<WorkspaceConnectionHealthBadge
													health={health}
													synced={status?.lastSuccessfulSyncAt != null}
												/>
											)}
											{separateAction ? (
												<Button size="sm" variant="outline" render={link}>
													{repair ?? `Open ${entry.displayName}`}
												</Button>
											) : (
												<ChevronRight className="size-4 text-muted-foreground" aria-hidden />
											)}
										</ItemActions>
									</Item>
								</li>
							);
						})}
					</ItemGroup>
				))}
		</Section>
	);
}

function visibleHealth(status: ConnectionSyncStatus | undefined) {
	const health = status?.activeJob == null ? status?.health : "SYNCING";
	const eventsOnly =
		status?.backfillSupported === false &&
		status.lastEventProcessedAt !== undefined &&
		status.lastSuccessfulSyncAt === undefined;
	return eventsOnly && health === "HEALTHY" ? undefined : health;
}
