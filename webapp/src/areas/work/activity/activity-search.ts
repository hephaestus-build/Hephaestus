import { z } from "zod";
import { WORK_ITEM_ID } from "@/areas/work/items/work-item-id";
import { outlineFilterSchema } from "@/areas/work/outline/outline-filter";
import { choices } from "@/areas/work/work-address";

import {
	type DetailStackEntry,
	detailStackSchema,
} from "@/components/patterns/details/drawer/detail-stack";
import type { Arrival } from "@/integrations/items/ArrivalTarget";
import { itemOfLevel, parseWorkLevels, type WorkLevel } from "@/integrations/levels/level-kinds";
import { pageViewSchema } from "@/lib/commands/page-view";
import { toDayParam } from "@/lib/date-range-search";
import { multiValue } from "@/lib/search-params";

import { ACTIVITY_PRESETS, DEFAULT_ACTIVITY_PRESET, EARLIEST_CUSTOM_DAY } from "./activity-period";

export const ACTIVITY_CATEGORIES = ["pull-requests", "reviews", "comments", "issues"] as const;

export type ActivityCategory = (typeof ACTIVITY_CATEGORIES)[number];

/**
 * Your tab opens the work of a query (`list:type=github.pull_request`), one category of the
 * reader's work, an item, and a part of the item.
 */
export const SELF_WORK_LEVEL_KINDS = ["list", "activity", "item", "part"] as const;

/**
 * The Workspace tab also opens a person, by login as today's reads name them: `person:ada`. A
 * category or a list opens over its person: `[person:ada, activity:reviews]` is Ada's reviews.
 */
export const WORKSPACE_WORK_LEVEL_KINDS = ["person", ...SELF_WORK_LEVEL_KINDS] as const;

export type WorkStackKind = (typeof WORKSPACE_WORK_LEVEL_KINDS)[number];

const LEVEL_ID_MAX = 512;

/**
 * The levels the address opens on a tab with these kinds, up to the first one that no link could
 * have put there (`parseWorkLevels`) or that no read answers: an item id that is none, a category
 * the page does not know, or a category with no person on a tab that opens people.
 */
export function workStack<TKind extends WorkStackKind>(
	raw: string[] | undefined,
	kinds: readonly TKind[],
): WorkLevel<TKind>[] {
	const opensPeople = kinds.some((kind) => kind === "person");
	return parseWorkLevels(raw, kinds, ({ kind, id }, context) => {
		if (id.length > LEVEL_ID_MAX) {
			return false;
		}
		if (kind === "item") {
			return WORK_ITEM_ID.test(itemOfLevel(id).id);
		}
		if (kind === "activity") {
			return isActivityCategory(id) && (!opensPeople || context.person !== undefined);
		}
		return true;
	});
}

/** The category that the open levels list, if one is open. */
export function openCategory(levels: readonly WorkLevel[]): ActivityCategory | undefined {
	const id = levels.find(({ kind }) => kind === "activity")?.id;
	return id !== undefined && isActivityCategory(id) ? id : undefined;
}

type ActivityLevel = DetailStackEntry<"person" | "activity">;

export function categoryLevel(category: ActivityCategory): ActivityLevel {
	return { kind: "activity", id: category };
}

export function personLevel(login: string): ActivityLevel {
	return { kind: "person", id: login };
}

function isActivityCategory(value: string): value is ActivityCategory {
	return ACTIVITY_CATEGORIES.some((category) => category === value);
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

/** The columns the people table sorts by, as the URL names them. */
export const PEOPLE_SORTS = [
	"last-work",
	"contributions",
	"pull-requests",
	"reviews",
	"issues",
	"active-weeks",
	"name",
] as const;

export type PeopleSort = (typeof PEOPLE_SORTS)[number];

/**
 * The people table's period, direction and repositories, by the names a reader can read: each
 * repository by its full path, `?repo=acme/api&sort=reviews`.
 */
const peopleSearchSchema = periodSearchSchema.extend({
	repo: multiValue,
	// Absent is the column's own first direction: newest or most first, and A to Z for a name.
	dir: z.enum(["asc", "desc"]).optional().catch(undefined),
});

/** The Workspace tab of Work adds a team, by its slug: `?team=core&repo=acme/api&sort=name`. */
const workspaceActivityFilterSchema = peopleSearchSchema.extend({
	// Each tab supplies its own default when the address omits the list.
	list: z.enum(["timeline", "trends", "people", "open"]).optional().catch(undefined),
	sort: z.enum(["last-work", "name"]).default("last-work").catch("last-work"),
	// The default parser reads `team=2024` as a number; a slug is text either way.
	team: z.coerce.string().min(1).optional().catch(undefined),
});

export const WORK_SEARCH_DEFAULTS = workspaceActivityFilterSchema.parse({});

/** What the table of Work groups its rows by, as the address and the counts read name it. */
export const WORK_GROUPS = ["type", "week"] as const;

export type WorkGroup = (typeof WORK_GROUPS)[number];

/** Work reads its two tabs from one address: `?view=yours` is the reader's own. */
export const workSearchSchema = workspaceActivityFilterSchema.extend({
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
	...detailStackSchema(WORKSPACE_WORK_LEVEL_KINDS).shape,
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
export type ActivityList = NonNullable<WorkSearch["list"]>;
export type WorkspaceActivityView = Exclude<ActivityList, "open">;
export type PersonalActivityView = Exclude<ActivityList, "people">;

/** Whether a column first lists newest or most first: only a name runs A to Z. */
function sortsDescFirst(sort: PeopleSort): boolean {
	return sort !== "name";
}

/** The order the URL's sort and direction name; an absent direction is the column's first one. */
export function peopleOrder(sort: PeopleSort, dir: "asc" | "desc" | undefined) {
	return { sort, desc: dir === undefined ? sortsDescFirst(sort) : dir === "desc" };
}

/** The direction to write for an order, none when it is the column's first one. */
export function peopleDir(sort: PeopleSort, desc: boolean): "asc" | "desc" | undefined {
	if (desc === sortsDescFirst(sort)) {
		return undefined;
	}
	return desc ? "desc" : "asc";
}
