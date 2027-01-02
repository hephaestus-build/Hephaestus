import type { ReactElement } from "react";

import type { IncompleteTool, WorkCounts } from "@/api/types.gen";
import { byProvider, workTypeOfKind } from "@/domain/integrations/registry";
import { formatCalendarDate } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { andList, hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import type { WorkGroup } from "@/modules/context/queries/activity/activity-search";
import { filtersOf } from "./work-address";
import type { WorkItem } from "./work-reads";
import { itemOfLatest } from "./work-rows";

export interface GroupCount {
	tool: string;
	kind: string;
	label: string;
	count: number;
	link: ReactElement;
}

export interface WorkTableGroup {
	key: string;
	name: string;
	/** The page of the person of the group. */
	nameLink?: ReactElement;
	/** The name of the tool of the type. Two tools can have one word for a type, such as "Issues". */
	tool?: string;
	showAllLink: ReactElement;
	/** The latest work of the group, at most three items. */
	items: readonly WorkItem[];
	latest?: Date;
	weeks?: readonly number[];
	/** Absent for a person, and where the tool did not answer in full, which is not zero. */
	count?: GroupCount;
}

export type WorkTableState = PanelState<{
	groups: readonly WorkTableGroup[];
	/** The table counts the work as it is now, not the work of a period. */
	current?: boolean;
	/** The server gives only the first groups. */
	cut?: boolean;
	/** The tools that did not answer in full, so work of them can be missing. */
	incomplete?: readonly IncompleteTool[];
	refreshFailure?: RefreshFailure;
}>;

export interface CountedBy {
	by: WorkGroup;
	/** The link of the query of a group: the list of its work. */
	listLink: (query: string) => ReactElement;
	/** The page of a person in People. */
	personLink?: (key: string) => ReactElement;
	/** The word of a tool for a status of its type. */
	statusName?: (type: string, status: string) => string | undefined;
}

/** Names the tools that did not answer in full, with their server where the reader has several. */
export function incompleteText(incomplete: readonly IncompleteTool[]) {
	const tools = incomplete.map(({ tool, name }) => {
		const known = byProvider.get(tool)?.name ?? "One tool";
		return hasText(name) ? `${known} (${name})` : known;
	});
	return `${andList.format(tools)} did not answer in full, so some work can be missing.`;
}

const WEEKS = 12;

/** The groups of the counts, in the order of the server and in the words of each tool. */
export function groupsOfCounts(
	counts: Pick<WorkCounts, "groups">,
	{ by, listLink, personLink, statusName }: CountedBy,
): WorkTableGroup[] {
	// The table shows what a person worked on. Their numbers never stand beside those of others.
	const numbered = by !== "person";
	return counts.groups.flatMap((group) => {
		const key = group.by[by];
		if (key === undefined) {
			return [];
		}
		const typeKey = by === "type" ? key : (filtersOf(group.query).type?.[0] ?? "");
		const type = workTypeOfKind(typeKey);
		const names = {
			type: type?.label ?? group.latest[0]?.reference.noun.many ?? key,
			status: statusName?.(typeKey, key) ?? "Unknown status",
			week: `Week of ${formatCalendarDate(new Date(key))}`,
			person: group.person?.name ?? "Unknown person",
		} satisfies Record<WorkGroup, string>;
		return [
			{
				key,
				name: names[by],
				nameLink: group.person && personLink?.(group.person.key),
				tool: by === "type" && type ? byProvider.get(type.provider)?.name : undefined,
				showAllLink: listLink(group.query),
				items: group.latest.map((item) => itemOfLatest(item)),
				latest: group.at,
				weeks: numbered ? group.weeks?.slice(-WEEKS) : undefined,
				count:
					numbered && type && group.count !== undefined
						? {
								tool: type.provider,
								kind: type.kind,
								label: type.label,
								count: group.count,
								link: listLink(group.query),
							}
						: undefined,
			},
		];
	});
}
