import { subDays } from "date-fns";
import { z } from "zod";

import type { GetWorkCountsData } from "@/api/types.gen";
import { fromDayParam } from "@/lib/date-range-search";

import {
	type ActivityPeriod,
	periodUtcDays,
} from "@/modules/context/queries/activity/activity-period";
import type { WorkSearch } from "@/modules/context/queries/activity/activity-search";
import type { WorkQuery } from "./work-address";
import { groupOf, queryOf } from "./work-pages";

export type WorkFilters = Omit<NonNullable<GetWorkCountsData["query"]>, "by">;

/** The statuses that the list of work takes. A tool can have more, which only its own page filters by. */
export const WORK_STATUSES = [
	"draft",
	"changes",
	"failed",
	"review",
	"merge",
	"open",
	"merged",
	"closed",
] as const;

const texts = z.array(z.string()).optional();

/** The filters that the list of work and its counts take. The server refuses every other key. */
const filters = z.strictObject({
	of: z.enum(["items", "activity"]).optional(),
	tool: texts,
	type: texts,
	status: z.array(z.enum(WORK_STATUSES)).optional(),
	repository: texts,
	project: texts,
	team: texts,
	group: texts,
	person: texts,
	role: z.enum(["author", "reviewer", "team-reviewer", "reviewed", "assignee"]).optional(),
	from: z.string().optional(),
	to: z.string().optional(),
	stage: z.enum(["opened", "review", "merged"]).optional(),
	measure: z.enum(["first-review", "merge"]).optional(),
	event: z.string().optional(),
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
	return { filters: { ...asked, ...days, of: "activity" }, period };
}

/** The filters of which a list needs one. The server refuses a list of the work of all tools and people. */
const NARROWING = [
	"tool",
	"type",
	"person",
	"status",
	"stage",
	"measure",
	"repository",
	"project",
	"team",
	"group",
] as const satisfies readonly (keyof WorkFilters)[];

/** Whether the server lists the work of a question. It counts the work of every question. */
export function isListed(question: WorkQuestion): boolean {
	return NARROWING.some((key) => question.filters[key] !== undefined);
}

/** The statuses of work that is finished. Every other status is one of work that is open now. */
const FINISHED = new Set(["merged", "closed"]);

/**
 * What the table of the page asks. Open work is there whatever the period, so a filter of open
 * statuses asks for the work as it is now. Any other fact of stored work, such as "Merged" or
 * "Reviewed", asks for the work that changed in the period of the page.
 */
export function tableQuestion(
	search: WorkSearch,
	{ period, today }: { period: ActivityPeriod; today: Date },
): WorkQuestion | undefined {
	const query = queryOf(search);
	const byStatus = groupOf(search) === "status";
	const stored = byStatus || query.status !== undefined || query.role !== undefined;
	const open = query.status?.every((status) => !FINISHED.has(status)) === true;
	const days = stored && !open ? periodUtcDays(period, today) : undefined;
	return workQuestion(
		// The days of the page are not those of a query, which names the day after the last one.
		{ ...query, from: days?.from, to: days?.to, rest: byStatus ? "of=items" : undefined },
		{ own: search.view !== "workspace", period, today },
	);
}
