import type {
	ConnectionDetail,
	ConnectionProgress,
	IntegrationCatalogEntry,
	ScopeWords,
	WorkSource,
} from "@/api/types.gen";
import { refKey } from "@/domain/items/item-reference";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { count } from "@/domain/items/work-nouns";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import {
	UNKNOWN_SETUP_SUMMARY,
	type WorkspaceSetupRow,
} from "@/domain/workspaces/workspace-setup-row";

import { workSourceSettings } from "./setup";
import { workSourceSetup } from "./work-source-setup";

export type SyncFact =
	/** The read of the progress failed, or the counts cannot prove it. */
	| { status: "unknown" }
	| { status: "empty" }
	| { status: "syncing"; percent?: number }
	/** Connected and never synced, with no sync running now. */
	| { status: "waiting" }
	| { status: "synced"; total: number };

/**
 * The progress of a connection, claimed only as far as the server's answer proves it. "Synced" needs
 * every resource synced and none failing; a successful job alone does not prove it, since it can
 * finish with warnings or predate a resource added later.
 */
export function syncFact(progress: ConnectionProgress | undefined): SyncFact {
	if (progress === undefined) {
		return { status: "unknown" };
	}
	const { total, pending, errored } = progress.included;
	if (total > 0 && pending === 0 && errored === 0) {
		return { status: "synced", total };
	}
	const job = progress.activeJob;
	if (job?.status === "RUNNING") {
		const { itemsProcessed, itemsTotal } = job;
		return {
			status: "syncing",
			percent:
				itemsProcessed === undefined || itemsTotal === undefined || itemsTotal === 0
					? undefined
					: Math.floor((100 * itemsProcessed) / itemsTotal),
		};
	}
	if (job?.status === "PENDING" || progress.lastSuccessfulSyncAt === undefined) {
		return { status: "waiting" };
	}
	// A sync finished and found nothing to sync. Pending or failing resources after an earlier
	// sync cannot be judged from the counts alone.
	return total === 0 ? { status: "empty" } : { status: "unknown" };
}

export interface SetupSource extends WorkSource {
	scope?: ScopeWords;
	progress?: SyncFact;
}

function sourceKey({ reference }: Pick<WorkSource, "reference">) {
	return isAvailableReference(reference) ? refKey(reference) : undefined;
}

/** Each source with the progress of its own connection, where its tool's summary shows one. */
export function setupSources(
	sources?: WorkSource[],
	catalog?: IntegrationCatalogEntry[],
	connections?: Pick<ConnectionDetail, "reference" | "state" | "progress">[],
): SetupSource[] | undefined {
	const scopes = new Map(catalog?.map((entry) => [sourceKey(entry), entry.scope]));
	const active = new Map(
		connections
			?.filter((connection) => connection.state === "ACTIVE")
			.map((connection) => [sourceKey(connection), connection]),
	);
	return sources?.map((source) => {
		const { reference } = source;
		const key = sourceKey(source);
		if (key === undefined || !isAvailableReference(reference)) {
			return source;
		}
		const connection = active.get(key);
		const showsProgress =
			connection !== undefined &&
			workSourceSettings(reference.origin.provider).syncProgress === true;
		return {
			...source,
			scope: scopes.get(key),
			progress: showsProgress ? syncFact(connection.progress) : undefined,
		};
	});
}

/** One setup row for each tool. Without an answer, one row says that it does not know. */
export function sourceSetupRows(sources: readonly SetupSource[] | undefined): WorkspaceSetupRow[] {
	if (sources === undefined) {
		return [{ id: "sources", title: "Tools", status: "unknown", summary: UNKNOWN_SETUP_SUMMARY }];
	}
	if (sources.length === 0) {
		return [{ id: "sources", title: "Tools", ...workSourceSetup() }];
	}
	const peers = sources.map(({ reference }) => reference);
	return sources.map((source): WorkspaceSetupRow => {
		const { reference, progress } = source;
		if (!isVisibleReference(reference)) {
			return { id: "sources", title: "Unavailable connection", ...workSourceSetup(source) };
		}
		const { scope } = workSourceSettings(reference.origin.provider, source.scope);
		const { status, summary } = workSourceSetup(source, peers, scope);
		const result = {
			id: "sources",
			source: refKey(reference),
			title: (
				<>
					<ItemScope items={peers}>
						<ItemReference to={reference} level="named" interactive={false} />
					</ItemScope>
					{/* A flex container drops a bare space between its items. */}
					{scope && <span className="whitespace-pre"> </span>}
					{scope?.many}
				</>
			),
			status,
			summary,
		} satisfies WorkspaceSetupRow;
		if (status === "done" && progress?.status === "synced" && scope) {
			result.summary = `${count(progress.total, scope)} synced.`;
		}
		if (status === "in-progress" && progress?.status === "waiting") {
			result.summary = "Waiting for the first sync. Work appears when it finishes.";
		}
		if (
			status === "in-progress" &&
			progress?.status === "syncing" &&
			progress.percent !== undefined
		) {
			result.summary = `Syncing · ${progress.percent}%. Work appears after the first sync.`;
		}
		return result;
	});
}
