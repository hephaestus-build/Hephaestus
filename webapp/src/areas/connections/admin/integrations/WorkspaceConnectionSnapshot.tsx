import { Link } from "@tanstack/react-router";

import type { ConnectionSyncStatus, IntegrationCatalogEntry } from "@/api/types.gen";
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

import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";
import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";

export interface ConnectionSnapshot {
	entry: IntegrationCatalogEntry;
	sync?: PanelState<{ statusRead: ConnectionSyncStatus }>;
}

export function WorkspaceConnectionSnapshot({
	workspaceSlug,
	view,
}: {
	workspaceSlug: string;
	view: PanelState<{ connections: readonly ConnectionSnapshot[] }>;
}) {
	const integrations = workspaceAdminEntries({ workspaceSlug, isOwner: false })
		.flatMap(({ pages }) => pages)
		.find(({ id }) => id === "integrations")?.link;
	return (
		<Section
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
							return (
								<Item render={<li />} variant="row" key={entry.kind}>
									<ItemContent>
										<ItemTitle>{entry.displayName}</ItemTitle>
										<WorkspaceConnectionStateNotice
											problem={entry.problem}
											kind={entry.kind}
											displayName={entry.displayName}
											notEnabled={entry.noActionReason === "NOT_ENABLED"}
										/>
										{status?.lastSuccessfulSyncAt && (
											<ItemDescription>
												Last synced <RelativeTime value={status.lastSuccessfulSyncAt} />
											</ItemDescription>
										)}
										{status !== undefined && status.lastSuccessfulSyncAt === undefined && (
											<ItemDescription>No completed sync</ItemDescription>
										)}
										{entry.connectionState !== "ACTIVE" && entry.problem == null && (
											<ItemDescription>Not connected</ItemDescription>
										)}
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
										{status && entry.problem == null && (
											<WorkspaceConnectionHealthBadge
												health={status.activeJob == null ? status.health : "SYNCING"}
												synced={status.lastSuccessfulSyncAt != null}
											/>
										)}
										{detail !== undefined && (
											<Button
												size="sm"
												variant="ghost"
												render={<Link to={detail} params={{ workspaceSlug }} />}
											>
												Open {entry.displayName}
											</Button>
										)}
									</ItemActions>
								</Item>
							);
						})}
					</ItemGroup>
				))}
		</Section>
	);
}
