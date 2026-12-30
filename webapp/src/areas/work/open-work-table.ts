import type { ReactElement } from "react";

import type { OpenWork, WorkItem as OpenWorkItem } from "@/api/types.gen";
import { groupOpenWork } from "@/areas/work/activity/open-work-groups";
import { byProvider, workType } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";

import type { WorkItem } from "./work-reads";
import type { WorkTableGroup, WorkTableState } from "./work-table";

/** The open work of the reader, one read per connection. */
export type OpenWorkReads = PanelState<{ openWork: readonly OpenWork[] }>;

interface OpenWorkOptions {
	/** The link of "Show all" in the group of one type, by the key of the type. */
	showAllLink?: (type: string) => ReactElement | undefined;
}

function rowOf(work: OpenWorkItem): WorkItem | undefined {
	const { reference } = work;
	if (!isAvailableReference(reference)) {
		return undefined;
	}
	return {
		id: reference.itemId ?? "",
		tool: reference.origin.provider,
		kind: reference.kind,
		reference,
		state: (reference.state?.code ?? work.state).toLowerCase(),
		draft: work.isDraft,
		labels: [],
		people: [],
		openedAt: work.createdAt,
		lastEventAt: work.updatedAt,
	};
}

/**
 * The work that waits for the reader, each row with the reason in the words of its tool. It notes
 * each item in `listed`, so that the groups by type hold the rest.
 */
function attentionOf(openWork: OpenWork, listed: Set<number>): WorkItem[] {
	const groups = groupOpenWork(openWork);
	const rows: WorkItem[] = [];
	for (const work of groups["review-requested"]) {
		const row = rowOf(work);
		if (row) {
			listed.add(work.id);
			const request = work.reviewers?.find(
				({ user, state }) => user.id === openWork.viewerId && state === "REQUESTED",
			);
			rows.push({
				...row,
				reason: byProvider.get(row.tool)?.reviewSections?.requests,
				reviewRequestedAt: request?.requestedAt,
			});
		}
	}
	for (const work of groups.returned) {
		const row = rowOf(work);
		if (row) {
			listed.add(work.id);
			const sections = byProvider.get(row.tool)?.reviewSections;
			rows.push({
				...row,
				reason: work.checks === "FAILURE" ? sections?.failed : sections?.changes,
			});
		}
	}
	return rows;
}

function latestOf(rows: readonly WorkItem[]) {
	let latest: Date | undefined;
	for (const { lastEventAt } of rows) {
		if (lastEventAt !== undefined && (latest === undefined || lastEventAt > latest)) {
			latest = lastEventAt;
		}
	}
	return latest;
}

const newestFirst = (a: WorkItem, b: WorkItem) =>
	(b.lastEventAt?.getTime() ?? 0) - (a.lastEventAt?.getTime() ?? 0);

/**
 * The reader's open work as the groups of the table: the work that waits for the reader, pinned,
 * and the rest in one group per type in the words of its tool. The read lists each item once per
 * list it is in, so the page shows an item once.
 */
export function openWorkTableState(
	state: OpenWorkReads,
	{ showAllLink }: OpenWorkOptions = {},
): WorkTableState {
	if (state.status !== "ready") {
		return state;
	}
	const seen = new Set<number>();
	const attention = state.openWork.flatMap((openWork) => attentionOf(openWork, seen));
	const types = new Map<string, { name: string; type?: string; rows: WorkItem[] }>();
	for (const openWork of state.openWork) {
		const lists = [
			openWork.reviewRequests,
			openWork.teamReviewRequests,
			openWork.pullRequests,
			openWork.issues,
		];
		for (const work of lists.flatMap((list) => list.content)) {
			const row = rowOf(work);
			if (row === undefined || seen.has(work.id)) {
				continue;
			}
			seen.add(work.id);
			const type = workType(row.tool, row.kind);
			const name = type?.label ?? row.reference.noun.many;
			const group = types.get(name) ?? { name, type: type?.key, rows: [] };
			group.rows.push(row);
			types.set(name, group);
		}
	}
	const groups = Array.from(types.values(), ({ name, type, rows }): WorkTableGroup => {
		rows.sort(newestFirst);
		return {
			key: name,
			name,
			showAllLink: type === undefined ? undefined : showAllLink?.(type),
			rows: { status: "ready", page: { content: rows } },
			latest: latestOf(rows),
		};
	});
	return {
		status: "ready",
		groups,
		pinned:
			attention.length > 0
				? {
						key: "attention",
						name: "Needs your attention",
						rows: { status: "ready", page: { content: attention } },
						latest: latestOf(attention),
					}
				: undefined,
	};
}

/** Whether a list of the read is cut, so the table does not hold all open work. */
export function openWorkIsCut(openWork: readonly OpenWork[]): boolean {
	return openWork.some((read) =>
		[read.reviewRequests, read.teamReviewRequests, read.pullRequests, read.issues].some(
			(list) => list.hasMore,
		),
	);
}
