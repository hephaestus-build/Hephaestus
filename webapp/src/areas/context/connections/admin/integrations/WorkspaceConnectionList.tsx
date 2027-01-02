import { ChevronRightIcon, PlusIcon } from "lucide-react";
import type { ReactElement } from "react";

import type { ActiveSync, ConnectionDetail } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { count } from "@/domain/items/work-nouns";
import { formatDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { connectionName } from "./connection-name";

import { connectionProblemCopy, repairLinkLabel } from "./connection-problem-copy";
import { jobTypeLabel, waitsToContinue } from "./sync-format";

export interface WorkspaceConnectionRow {
	connection: ConnectionDetail;
	/** Opens the connection. The row is this link. */
	link: ReactElement;
}

export interface WorkspaceConnectionTool {
	kind: string;
	name: string;
	mark?: Glyph;
	/** What a connection of this tool includes, in the tool's own word. */
	scope: { one: string; many: string };
	/** What a connection of this tool brings. The list says it while the tool has none. */
	offers?: string;
	/** Present while an admin can connect one more here. */
	add?: { label: string; rest: string; link: ReactElement };
	connections: readonly WorkspaceConnectionRow[];
}

export interface WorkspaceConnectionListProps {
	tools: readonly WorkspaceConnectionTool[];
}

function percent({ itemsProcessed: processed, itemsTotal: total }: ActiveSync) {
	return processed != null && total != null && total > 0
		? ` · ${Math.min(100, Math.round((processed / total) * 100))}%`
		: "";
}

/** One line: what stops the connection, or else how current it is. */
function ConnectionState({ connection, name }: { connection: ConnectionDetail; name: string }) {
	if (connection.noActionReason === "ERASING") {
		return "Deleting data";
	}
	if (connection.state === "DISCONNECTED") {
		// The date is a plan. Nothing here says that the deletion ran.
		return connection.eraseAfter
			? `Disconnected · Data deletion scheduled for ${formatDate(connection.eraseAfter)}`
			: "Disconnected";
	}
	if (connection.noActionReason === "PAUSED") {
		return connection.pause ? (
			<>
				Paused <RelativeTime value={connection.pause.since} tooltip={false} />
			</>
		) : (
			"Paused"
		);
	}
	const notEnabled = connection.noActionReason === "NOT_ENABLED";
	if (connection.problem) {
		return (
			<span
				className={connection.noActionReason === "PROBLEM" ? "text-destructive" : "text-warning"}
			>
				{connectionProblemCopy(connection.problem, connection.kind, name, notEnabled).title}
			</span>
		);
	}
	if (notEnabled) {
		return "Not enabled on this instance";
	}
	if (connection.state !== "ACTIVE") {
		return "Setup incomplete";
	}
	const { progress } = connection;
	// Absent is not known. It is not "never".
	if (!progress) {
		return "Sync status not known";
	}
	const job = progress.activeJob;
	if (job && !waitsToContinue(job)) {
		return job.status === "PENDING"
			? `${jobTypeLabel(job.type)} queued`
			: `${jobTypeLabel(job.type)} running${percent(job)}`;
	}
	return progress.lastSuccessfulSyncAt ? (
		<>
			Last synced <RelativeTime value={progress.lastSuccessfulSyncAt} tooltip={false} />
		</>
	) : (
		"Waiting for first sync"
	);
}

function ConnectionRow({
	connection,
	link,
	scope,
	tool,
}: WorkspaceConnectionRow & Pick<WorkspaceConnectionTool, "scope"> & { tool: string }) {
	const displayName = connection.displayName ?? tool;
	const included = connection.state === "ACTIVE" ? connection.progress?.included : undefined;
	const step =
		connection.noActionReason === "NOT_ENABLED"
			? undefined
			: (repairLinkLabel(connection.problem, connection.kind, displayName) ??
				(connection.nextAction === "RECONNECT" ? "Reconnect" : undefined));
	const name = connectionName(connection.reference);
	return (
		<li>
			<Item render={link} size="sm">
				<ItemContent>
					<ItemTitle>
						{name}
						{/* A list of links leaves out the heading of the tool, and two tools can have an account of one name. */}
						{name !== displayName && <span className="sr-only">, {displayName}</span>}
					</ItemTitle>
					<ItemDescription>
						<ConnectionState connection={connection} name={displayName} />
					</ItemDescription>
				</ItemContent>
				<ItemActions>
					{included && (
						<span className="flex flex-wrap items-center justify-end gap-x-1.5 text-muted-foreground tabular-nums max-sm:hidden">
							{count(included.total, scope)}
							{included.errored > 0 && (
								<span className="text-destructive">
									· {formatNumber(included.errored)} with sync errors
								</span>
							)}
							{included.stale > 0 && (
								<span className="text-warning">· {formatNumber(included.stale)} out of date</span>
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
 * list. A tool without a connection is its heading, what it brings, and its add link.
 */
export function WorkspaceConnectionList({ tools }: WorkspaceConnectionListProps) {
	return (
		<div className="flex flex-col gap-8">
			{tools.map(({ kind, name, mark: Mark, scope, offers, add, connections }) => (
				<Section
					key={kind}
					description={connections.length === 0 ? offers : undefined}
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
								<ConnectionRow key={row.connection.id} {...row} scope={scope} tool={name} />
							))}
						</ul>
					)}
				</Section>
			))}
		</div>
	);
}
