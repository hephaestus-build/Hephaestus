import {
	CircleDashedIcon,
	CircleXIcon,
	EyeIcon,
	GitMergeIcon,
	GitPullRequestDraftIcon,
	MessageSquareDiffIcon,
} from "lucide-react";

import type { GetWorkCountsData, WorkCounts } from "@/api/types.gen";

import type { OverviewOpenWork } from "./work-overview";

const ICON = "size-4 shrink-0 text-muted-foreground";

/**
 * The statuses of an open request as the server names them, in the order of the lanes. The order
 * is fixed, and never that of the counts. `/tools` gives each tool its own words for them: until
 * the page reads it, one set of words stands here for every tool.
 */
const OPEN_STATUSES = [
	{ status: "review", label: "Review requested", icon: <EyeIcon aria-hidden className={ICON} /> },
	{
		status: "open",
		label: "No review requested",
		icon: <CircleDashedIcon aria-hidden className={ICON} />,
	},
	{
		status: "changes",
		label: "Changes requested",
		icon: <MessageSquareDiffIcon aria-hidden className={ICON} />,
	},
	{ status: "merge", label: "Approved", icon: <GitMergeIcon aria-hidden className={ICON} /> },
	{ status: "failed", label: "Checks failing", icon: <CircleXIcon aria-hidden className={ICON} /> },
	{
		status: "draft",
		label: "Draft",
		icon: <GitPullRequestDraftIcon aria-hidden className={ICON} />,
	},
] as const;

export type OpenStatus = (typeof OPEN_STATUSES)[number]["status"];

/** What the count of the open work of one type asks: every open status of the type, by status. */
export function openWorkQuery(type: string) {
	return {
		type: [type],
		status: OPEN_STATUSES.map(({ status }) => status),
		by: ["status"],
	} satisfies GetWorkCountsData["query"];
}

/**
 * The open work of one type from its count by status. The total and each lane are the server's
 * numbers and carry the server's queries. A type without a total is work that this reader can
 * read nowhere: it has no entry, and no zero.
 */
export function openWorkOf(
	type: { key: string; label: string; provider: string },
	counts: Pick<WorkCounts, "total" | "groups">,
): OverviewOpenWork | undefined {
	const { total, groups } = counts;
	if (total === undefined) {
		return undefined;
	}
	return {
		key: type.key,
		title: type.label,
		provider: type.provider,
		axis: "Open for",
		total: total.count,
		query: total.query,
		lanes: OPEN_STATUSES.flatMap(({ status, label, icon }) => {
			const group = groups.find(({ by }) => by.status === status);
			return group?.count === undefined
				? []
				: [
						{
							key: status,
							label,
							icon,
							count: group.count,
							oldest: group.oldest,
							query: group.query,
						},
					];
		}),
	};
}
