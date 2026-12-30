import { ChevronRightIcon, PlusIcon } from "lucide-react";
import type { ReactElement } from "react";

import type { ConnectionSyncStatus, IntegrationCatalogEntry } from "@/api/types.gen";
import { syncStatusOf } from "@/areas/connections/lib/live-connection";
import { connectionScope } from "@/areas/connections/lib/settings";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/integrations/items/ItemReference";
import { count, refText } from "@/integrations/items/sentence";
import { formatDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { LoadState } from "@/lib/panel-state";

import { connectionProblemCopy, repairLinkLabel } from "./connection-problem-copy";
import {
	freshnessTone,
	isActiveSyncJob,
	jobTypeLabel,
	neverSyncedLabel,
	waitsToContinue,
} from "./sync-format";

export interface WorkspaceConnectionRow {
	entry: IntegrationCatalogEntry;
	/** The sync reading of this connection. A connection that ended has none. */
	status?: ConnectionSyncStatus;
	statusState: LoadState;
	/** Opens the connection. The row is this link. */
	link: ReactElement;
}

export interface WorkspaceConnectionTool {
	kind: string;
	name: string;
	mark?: Glyph;
	/** Present while an admin can connect one more here. */
	add?: { label: string; rest: string; link: ReactElement };
	connections: readonly WorkspaceConnectionRow[];
}

export interface WorkspaceConnectionListProps {
	tools: readonly WorkspaceConnectionTool[];
}

function percent(job: NonNullable<ConnectionSyncStatus["activeJob"]>) {
	const { itemsProcessed: processed, itemsTotal: total } = job;
	return processed != null && total != null && total > 0
		? ` · ${Math.min(100, Math.round((processed / total) * 100))}%`
		: "";
}

/** One line: what stops the connection, or else how current it is. */
function ConnectionState({ entry, status, statusState }: Omit<WorkspaceConnectionRow, "link">) {
	if (entry.noActionReason === "ERASING") {
		return "Deleting data";
	}
	if (entry.connectionState === "DISCONNECTED") {
		// The date is a plan. Nothing here says that the deletion ran.
		return entry.eraseAfter
			? `Disconnected · Data deletion scheduled for ${formatDate(entry.eraseAfter)}`
			: "Disconnected";
	}
	const notEnabled = entry.noActionReason === "NOT_ENABLED";
	if (entry.problem) {
		return (
			<span className={entry.noActionReason === "PROBLEM" ? "text-destructive" : "text-warning"}>
				{connectionProblemCopy(entry.problem, entry.kind, entry.displayName, notEnabled).title}
			</span>
		);
	}
	if (notEnabled) {
		return "Not enabled on this instance";
	}
	if (entry.connectionState !== "ACTIVE") {
		return "Setup incomplete";
	}
	if (statusState.status === "loading") {
		return <Skeleton className="h-4 w-40" />;
	}
	if (statusState.status === "error" || !status) {
		return "Couldn’t load sync status";
	}
	const job = status.activeJob;
	if (job && isActiveSyncJob(job) && !waitsToContinue(job)) {
		if (job.cancelRequested) {
			return `${jobTypeLabel(job.type)} stopping`;
		}
		return job.status === "PENDING"
			? `${jobTypeLabel(job.type)} queued`
			: `${jobTypeLabel(job.type)} running${percent(job)}`;
	}
	return status.lastSuccessfulSyncAt ? (
		<>
			Last synced{" "}
			<RelativeTime
				value={status.lastSuccessfulSyncAt}
				tone={freshnessTone(status.freshness)}
				tooltip={false}
			/>
		</>
	) : (
		neverSyncedLabel(status.health)
	);
}

function ConnectionRow({ entry, status: reading, statusState, link }: WorkspaceConnectionRow) {
	const active = entry.connectionState === "ACTIVE";
	const status = active ? syncStatusOf(entry, reading) : undefined;
	const step =
		entry.noActionReason === "NOT_ENABLED"
			? undefined
			: (repairLinkLabel(entry.problem, entry.kind, entry.displayName) ??
				(entry.nextAction === "RECONNECT" ? "Reconnect" : undefined));
	return (
		<li>
			<Item render={link} size="sm">
				<ItemContent>
					<ItemTitle>
						{/* The mark of the reference says "Tool". The row starts with the name of the connection. */}
						<span className="sr-only">{refText(entry.reference, "placed")}</span>
						<span aria-hidden>
							<ItemReference to={entry.reference} level="placed" interactive={false} />
						</span>
					</ItemTitle>
					<ItemDescription>
						<ConnectionState entry={entry} status={status} statusState={statusState} />
					</ItemDescription>
				</ItemContent>
				<ItemActions>
					{status && (
						<span className="flex flex-wrap items-center justify-end gap-x-1.5 text-muted-foreground tabular-nums max-sm:hidden">
							{count(status.resourceCounts.total, connectionScope(entry))}
							{status.resourceCounts.errored > 0 && (
								<span className="text-destructive">
									· {formatNumber(status.resourceCounts.errored)} with sync errors
								</span>
							)}
							{status.resourceCounts.stale > 0 && (
								<span className="text-warning">
									· {formatNumber(status.resourceCounts.stale)} out of date
								</span>
							)}
						</span>
					)}
					{step !== undefined && <span className="font-medium">{step}</span>}
					<ChevronRightIcon aria-hidden className="size-4 text-muted-foreground" />
				</ItemActions>
			</Item>
		</li>
	);
}

/**
 * The connections of a workspace, by tool. Integrations and the creation of a workspace show the same
 * list. A tool without a connection is its heading and its add link.
 */
export function WorkspaceConnectionList({ tools }: WorkspaceConnectionListProps) {
	return (
		<div className="flex flex-col gap-8">
			{tools.map(({ kind, name, mark: Mark, add, connections }) => (
				<Section
					key={kind}
					title={
						<span className="flex items-center gap-2">
							{Mark && <Mark aria-hidden size={20} />}
							{name}
						</span>
					}
					actions={
						add && (
							<Button variant="outline" size="sm" render={add.link}>
								<PlusIcon aria-hidden data-icon="inline-start" />
								{add.label} <span className="sr-only">{add.rest}</span>
							</Button>
						)
					}
				>
					{connections.length > 0 && (
						<ul className="divide-y border-t">
							{connections.map((row) => (
								<ConnectionRow key={row.entry.connectionId} {...row} />
							))}
						</ul>
					)}
				</Section>
			))}
		</div>
	);
}
