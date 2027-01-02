import type { CursorPageDtoWorkItemRow, VisibleReference, WorkCountGroup } from "@/api/types.gen";
import { workType } from "@/domain/integrations/registry";
import { apiPull, openPull } from "@/domain/items/token-fixtures";
import { itemOfLatest } from "@/modules/context/queries/work/work-rows";
import { groupsOfCounts } from "@/modules/context/queries/work/work-table";
import { WorkAttention } from "@/modules/context/queries/work/WorkAttention";
import { WorkTable, type WorkTableProps } from "@/modules/context/queries/work/WorkTable";

import { board, issue, merge, notes, thread } from "@/stories/integrations/examples";
import { minutesBefore } from "@/stories/story-clock";

function latestOf(reference: VisibleReference, minutes: number) {
	return {
		id: reference.id,
		type: workType(reference.origin.provider, reference.kind)?.kind ?? reference.kind,
		reference,
		at: minutesBefore(minutes),
	};
}

function typeGroup(
	references: readonly [VisibleReference, ...VisibleReference[]],
	minutes: number,
	count: number | undefined,
	weeks?: number[],
): WorkCountGroup {
	const latest = references.map((reference, index) => latestOf(reference, minutes + index * 30));
	const { type } = latestOf(references[0], minutes);
	return {
		by: { type },
		query: `of=activity&type=${type}`,
		count,
		at: minutesBefore(minutes),
		weeks,
		latest,
	};
}

const byType = [
	typeGroup([openPull, apiPull], 5, 14, [2, 5, 3, 6]),
	typeGroup([merge], 40, 3, [0, 1, 1, 1]),
	typeGroup([thread], 75, 21, [4, 6, 8, 3]),
	typeGroup([issue], 180, 6, [1, 2, 0, 3]),
	typeGroup([notes], 400, 2, [0, 0, 1, 1]),
	// A tool that did not answer in full has no number, which is not zero.
	typeGroup([board], 900, undefined),
];

const byWeek = ["2026-12-28", "2026-12-21", "2026-12-14"].map((week, index): WorkCountGroup => ({
	by: { week },
	query: `from=${week}&of=activity&type=github.pull_request`,
	count: 6 - index,
	at: minutesBefore(60 + index * 7 * 24 * 60),
	latest: [latestOf(index === 0 ? openPull : apiPull, 60 + index * 7 * 24 * 60)],
}));

const listLink = (query: string) => <a href={`#list:${query}`} />;

export const groupOptions = [
	{ key: "week", label: "Week", link: <a href="?by=week" /> },
	{ key: "type", label: "Type", link: <a href="?by=type" /> },
	{ key: "status", label: "Status", link: <a href="?by=status" /> },
	{ key: "person", label: "Person", link: <a href="?by=person" /> },
] satisfies WorkTableProps["options"];

export const typeGroups = groupsOfCounts({ groups: byType }, { by: "type", listLink });
/** The issues of GitHub and those of GitLab, which both tools call "Issues". */
export const issueGroups = groupsOfCounts(
	{
		groups: [
			typeGroup([issue], 180, 6, [1, 2, 0, 3]),
			typeGroup(
				[{ ...issue, id: "93", kind: "gitlab.work_item", origin: merge.origin }],
				240,
				4,
				[2, 0, 1, 1],
			),
		],
	},
	{ by: "type", listLink },
);
/** The open pull requests by status, as GitHub names them. */
export const statusGroups = groupsOfCounts(
	{
		groups: (["review", "draft"] as const).map((status, index) => ({
			by: { status },
			query: `status=${status}&type=github.pull_request`,
			count: 4 - index,
			at: minutesBefore(30 + index * 60),
			latest: [latestOf(index === 0 ? openPull : apiPull, 30 + index * 60)],
		})),
	},
	{
		by: "status",
		listLink,
		statusName: (_type, status) => (status === "review" ? "Review requested" : "Draft"),
	},
);
export const weekGroups = groupsOfCounts({ groups: byWeek }, { by: "week", listLink });

/** The reader first, then the others by their latest work. A person has no number. */
export const personGroups = groupsOfCounts(
	{
		groups: [
			{ key: "member.7", name: "Ada Lovelace", minutes: 240, reference: openPull, count: 2 },
			{ key: "member.8", name: "Grace Hopper", minutes: 5, reference: apiPull, count: 9 },
		].map(({ key, name, minutes, reference, count }): WorkCountGroup => ({
			by: { person: key },
			person: { key, name, account: reference },
			query: `of=activity&person=${key}&type=github.pull_request`,
			count,
			at: minutesBefore(minutes),
			latest: [latestOf(reference, minutes)],
		})),
	},
	{ by: "person", listLink, personLink: (key) => <a href={`#person-${key}`} /> },
);

/** What waits for the reader and the table, as the route places them on a page of Work. */
export const attentionExample = (
	<WorkAttention
		state={{
			status: "ready",
			attention: {
				items: [
					{ ...itemOfLatest(latestOf(openPull, 5)), reason: "requests" },
					{ ...itemOfLatest(latestOf(apiPull, 35)), reason: "failed" },
				],
				more: [],
			},
		}}
		itemLink={(id) => <a href={`#work-${id}`} />}
		partLink={(part) => <a href={`#${part}`} />}
	/>
);

export const tableExample = (
	<WorkTable
		groupBy="type"
		options={groupOptions.slice(1, 2)}
		state={{ status: "ready", groups: typeGroups }}
		itemLink={(id) => <a href={`#work-${id}`} />}
	/>
);

/** A page of the list of work: one item of each tool. With a cursor, more work matches. */
export function workPage(nextCursor?: string): CursorPageDtoWorkItemRow {
	return {
		content: [openPull, merge, thread, notes, board].map((reference, index) => ({
			id: reference.id,
			type: workType(reference.origin.provider, reference.kind)?.kind ?? reference.kind,
			reference,
			people: [
				{
					role: "author" as const,
					person: { key: "ada", name: "Ada Lovelace", account: reference },
				},
			],
			lastEventAt: minutesBefore(5 + index * 60),
		})),
		nextCursor,
	};
}
