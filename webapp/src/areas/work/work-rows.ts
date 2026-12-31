import type { WorkItemRow, WorkLatest } from "@/api/types.gen";

import type { WorkItem } from "./work-reads";

/** The row of a list for an item of the list of work. */
export function itemOfRow(row: WorkItemRow): WorkItem {
	const { id, reference, status, people, openedAt, lastEventAt, waitingSince, requestedTeams } =
		row;
	return {
		id,
		reference,
		tool: reference.origin.provider,
		kind: reference.kind,
		draft: status === "draft",
		labels: [],
		people,
		openedAt,
		lastEventAt,
		reviewRequestedAt: waitingSince,
		requestedTeams,
		reason: waitingSince && "requests",
	};
}

/** The row of a list for one of the latest items of a group of counts, which names no people. */
export function itemOfLatest({ id, reference, at }: WorkLatest): WorkItem {
	return {
		id,
		reference,
		tool: reference.origin.provider,
		kind: reference.kind,
		labels: [],
		people: [],
		lastEventAt: at,
	};
}
