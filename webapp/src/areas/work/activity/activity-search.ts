import { z } from "zod";
import { WORK_ITEM_ID } from "@/areas/work/items/work-item-id";
import { outlineFilterSchema } from "@/areas/work/outline/outline-filter";
import { choices } from "@/areas/work/work-address";

import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import type { Arrival } from "@/integrations/items/ArrivalTarget";
import { itemOfLevel, parseWorkLevels, type WorkLevel } from "@/integrations/levels/level-kinds";
import { pageViewSchema } from "@/lib/commands/page-view";
import { toDayParam } from "@/lib/date-range-search";
import { multiValue } from "@/lib/search-params";

import { ACTIVITY_PRESETS, DEFAULT_ACTIVITY_PRESET, EARLIEST_CUSTOM_DAY } from "./activity-period";

export const ACTIVITY_CATEGORIES = ["pull-requests", "reviews", "comments", "issues"] as const;

export type ActivityCategory = (typeof ACTIVITY_CATEGORIES)[number];

/** Both tabs open the work of a query (`list:type=github.pull_request`), an item and a part of it. */
export const WORK_STACK_KINDS = ["list", "item", "part"] as const;

export type WorkStackKind = (typeof WORK_STACK_KINDS)[number];

const LEVEL_ID_MAX = 512;

/**
 * The levels the address opens, up to the first one that no link could have put there
 * (`parseWorkLevels`) or that no read answers, such as an item id that is none.
 */
export function workStack(raw: string[] | undefined): WorkLevel<WorkStackKind>[] {
	return parseWorkLevels(
		raw,
		WORK_STACK_KINDS,
		({ kind, id }) =>
			id.length <= LEVEL_ID_MAX && (kind !== "item" || WORK_ITEM_ID.test(itemOfLevel(id).id)),
	);
}

/** A day of a custom period, as the calendar offers them; any other day drops to the preset. */
const customDay = z.iso
	.date()
	.refine((day) => day >= toDayParam(EARLIEST_CUSTOM_DAY) && day <= toDayParam(new Date()))
	.optional()
	.catch(undefined);

/**
 * The period every activity page counts: a preset, `?range=1y`, or the days of a custom period,
 * `?from=2026-01-01&to=2026-03-31`, which win over the preset when both are valid.
 */
const periodSearchSchema = z.object({
	range: z.enum(ACTIVITY_PRESETS).default(DEFAULT_ACTIVITY_PRESET).catch(DEFAULT_ACTIVITY_PRESET),
	from: customDay,
	to: customDay,
});

/** The keys that follow the reader to the other activity page, and to another workspace. */
export const PERIOD_SEARCH_KEYS = ["range", "from", "to"] as const;

/**
 * The filters of the page: its period, the repositories by the full path that a reader can read,
 * `?repo=acme/api`, and the team by its slug, `?team=core`.
 */
const pageFilterSchema = periodSearchSchema.extend({
	repo: multiValue,
	// The default parser reads `team=2024` as a number; a slug is text either way.
	team: z.coerce.string().min(1).optional().catch(undefined),
});

export const WORK_SEARCH_DEFAULTS = pageFilterSchema.parse({});

/** What the table of Work groups its rows by, as the address and the counts read name it. */
export const WORK_GROUPS = ["type", "week"] as const;

export type WorkGroup = (typeof WORK_GROUPS)[number];

/** Work reads its two tabs from one address: `?view=yours` is the reader's own. */
export const workSearchSchema = pageFilterSchema.extend({
	view: pageViewSchema,
	// Absent is the first group of the view: `groupOf` in `work-pages.ts`.
	by: z.enum(WORK_GROUPS).optional().catch(undefined),
	// The filters of the table: `WorkQuery` in `work-address.ts` has their names. A type has its
	// tool in front, `gitlab.merge_request`. A status is a code of its tool.
	tool: choices,
	type: choices,
	status: choices,
	place: choices,
	// Only the workspace's view narrows to a person.
	person: choices,
	// The filters of one tool. They leave the address with the tool: `filterLink`.
	...outlineFilterSchema.shape,
	// An invalid source must fail the route's connection lookup. Absence would widen the read.
	source: z.coerce.string().min(1).max(128).optional().catch(""),
	...detailStackSchema(WORK_STACK_KINDS).shape,
	// What a link to work points at inside it, as `PART:id`, for the item level in front.
	at: z.coerce.string().optional().catch(undefined),
});

const arrivalSchema = z.object({
	part: z.enum(["COMMENT", "DESCRIPTION", "MESSAGE", "PASSAGE"]),
	id: z.string().regex(/\S/u).max(LEVEL_ID_MAX),
});

/** The comment, description, message or passage that `at` names, or none when it names none. */
export function arrivalOf(at: string | undefined): Arrival | undefined {
	const separator = at?.indexOf(":") ?? -1;
	const arrival = arrivalSchema.safeParse({
		part: at?.slice(0, separator),
		id: at?.slice(separator + 1),
	});
	return arrival.success ? arrival.data : undefined;
}

export type WorkSearch = z.infer<typeof workSearchSchema>;
