import {
	CircleDashedIcon,
	CircleXIcon,
	EyeIcon,
	GitMergeIcon,
	GitPullRequestDraftIcon,
	MessageSquareDiffIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import { z } from "zod";

import type { GetWorkCountsData, WorkCounts, WorkStatus } from "@/api/types.gen";

import type { OverviewOpenWork } from "./work-overview";

type Query = NonNullable<GetWorkCountsData["query"]>;

/** A type of work whose items the page counts: its key and its tool, with the tool's own words for it. */
export interface CountedType {
	key: string;
	/** The type as its tool names it: "Pull requests", "Merge requests". */
	label: string;
	provider: string;
	kind: string;
	/** The statuses of the type in the tool's order, each with the tool's word. */
	statuses: readonly WorkStatus[];
}

/** The statuses that the count takes as a filter. A status that this client does not know is not asked for. */
const counted = z.enum([
	"draft",
	"changes",
	"failed",
	"review",
	"merge",
	"open",
	"merged",
	"closed",
]) satisfies z.ZodType<NonNullable<Query["status"]>[number]>;

const ICON = "size-4 shrink-0 text-muted-foreground";

/** The mark of a status in a lane. The word and the order are the tool's; a status without a mark has none. */
const ICONS: Partial<Record<string, ReactNode>> = {
	review: <EyeIcon aria-hidden className={ICON} />,
	open: <CircleDashedIcon aria-hidden className={ICON} />,
	changes: <MessageSquareDiffIcon aria-hidden className={ICON} />,
	merge: <GitMergeIcon aria-hidden className={ICON} />,
	failed: <CircleXIcon aria-hidden className={ICON} />,
	draft: <GitPullRequestDraftIcon aria-hidden className={ICON} />,
};

const openStatuses = (type: Pick<CountedType, "statuses">) =>
	type.statuses.filter(({ open }) => open);

/**
 * What the count of the open work of one type asks: every status of the type that is open, by
 * status. A type without such a status has no open work to count, and no question.
 */
export function openWorkQuery(type: Pick<CountedType, "key" | "statuses">) {
	const status = openStatuses(type).flatMap(({ code }) => {
		const known = counted.safeParse(code);
		return known.success ? [known.data] : [];
	});
	return status.length === 0
		? undefined
		: ({ type: [type.key], status, by: ["status"] } satisfies Query);
}

/**
 * The open work of one type from its count by status. The total and each lane are the server's
 * numbers and carry the server's queries. The lanes stand in the tool's order of its statuses,
 * with the tool's words, and never in the order of the counts. A type without a total is work
 * that this reader can read nowhere: it has no entry, and no zero.
 */
export function openWorkOf(
	type: CountedType,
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
		lanes: openStatuses(type).flatMap(({ code, label }) => {
			const group = groups.find(({ by }) => by.status === code);
			return group?.count === undefined
				? []
				: [
						{
							key: code,
							label,
							icon: ICONS[code],
							count: group.count,
							oldest: group.oldest,
							query: group.query,
						},
					];
		}),
	};
}
