import { subDays } from "date-fns";
import { z } from "zod";

import type { GetWorkCountsData } from "@/api/types.gen";
import { fromDayParam } from "@/lib/date-range-search";

import { type ActivityPeriod, periodUtcDays } from "./activity/activity-period";
import type { WorkQuery } from "./work-address";

export type WorkFilters = Omit<NonNullable<GetWorkCountsData["query"]>, "by">;

const texts = z.array(z.string()).optional();

/** The filters that the list of work and its counts take. The server refuses every other key. */
const filters = z.strictObject({
	of: z.enum(["items", "activity"]).optional(),
	tool: texts,
	type: texts,
	status: z
		.array(z.enum(["draft", "changes", "failed", "review", "merge", "open", "merged", "closed"]))
		.optional(),
	person: texts,
	role: z.enum(["author", "reviewer", "reviewed", "assignee"]).optional(),
	from: z.string().optional(),
	to: z.string().optional(),
	stage: z.enum(["opened", "review", "merged"]).optional(),
	measure: z.enum(["first-review", "merge"]).optional(),
}) satisfies z.ZodType<WorkFilters>;

/** Facts that only stored work has. A question with one of them is not about a period of activity. */
const STORED = ["status", "role", "stage", "measure"] as const;

export interface WorkQuestion {
	filters: WorkFilters;
	/** The days that the question names. Without them it asks for the work as it is now. */
	period?: ActivityPeriod;
}

/**
 * What the list of work and its count are asked for a query, or `undefined` for a filter that
 * they do not take: show no list then, never a wider one. The query of a count goes on unchanged.
 * A query without days and without a fact of stored work asks for the activity of the period.
 */
export function workQuestion(
	{ rest, ...query }: WorkQuery,
	{ own, period, today }: { own: boolean; period: ActivityPeriod; today: Date },
): WorkQuestion | undefined {
	const read = filters.safeParse({
		...query,
		...Object.fromEntries(new URLSearchParams(rest)),
	});
	if (!read.success) {
		return undefined;
	}
	const asked = { ...read.data, person: read.data.person ?? (own ? ["me"] : undefined) };
	const stored = asked.of !== undefined || STORED.some((key) => asked[key] !== undefined);
	if (stored || asked.from !== undefined || asked.to !== undefined) {
		const from = fromDayParam(asked.from);
		const after = fromDayParam(asked.to);
		return {
			filters: stored ? asked : { ...asked, of: "activity" },
			period: from && after && { kind: "custom", from, to: subDays(after, 1) },
		};
	}
	const days = periodUtcDays(period, today);
	return days === undefined
		? { filters: asked }
		: { filters: { ...asked, ...days, of: "activity" }, period };
}
