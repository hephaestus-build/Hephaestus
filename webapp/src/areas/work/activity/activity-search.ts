import { z } from "zod";
import { WORK_ITEM_ID } from "@/areas/work/items/work-item-id";

import {
	type DetailStackEntry,
	detailStackSchema,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";
import { pageViewSchema } from "@/lib/commands/page-view";
import { toDayParam } from "@/lib/date-range-search";
import { multiValue } from "@/lib/search-params";

import { ACTIVITY_PRESETS, DEFAULT_ACTIVITY_PRESET, EARLIEST_CUSTOM_DAY } from "./activity-period";

export const ACTIVITY_CATEGORIES = ["pull-requests", "reviews", "comments", "issues"] as const;

export type ActivityCategory = (typeof ACTIVITY_CATEGORIES)[number];

/** A member can open an item from the timeline or from a category's timeline. */
export const SELF_ACTIVITY_LEVEL_KINDS = ["activity", "item"] as const;

/**
 * Workspace activity opens a person by login, `person:ada`, and one category of that person's
 * activity over it: `[person:ada, activity:reviews]` is Ada's reviews.
 */
export const WORKSPACE_ACTIVITY_LEVEL_KINDS = ["person", ...SELF_ACTIVITY_LEVEL_KINDS] as const;

export type ActivityLevel = DetailStackEntry<(typeof WORKSPACE_ACTIVITY_LEVEL_KINDS)[number]>;

export function categoryLevel(category: ActivityCategory): ActivityLevel {
	return { kind: "activity", id: category };
}

export function personLevel(login: string): ActivityLevel {
	return { kind: "person", id: login };
}

type ActivityLevelTarget =
	| {
			kind: "activity";
			category: ActivityCategory;
			/** Whose activity the level lists; without one, the page's. */
			person?: string;
	  }
	| { kind: "person"; login: string };

/** A level of the stack, with what it shows. */
export type ActivityStackEntry = ActivityLevel & { target: ActivityLevelTarget };

export type WorkStackEntry =
	| ActivityStackEntry
	| (DetailStackEntry<"item"> & { target: { kind: "item"; itemId: string } });

/**
 * The levels the URL opens on a page with these kinds, up to the first a hand-edited URL could not
 * have reached: a category the page does not know, a second person, a second category level for
 * the same owner, or a category with no owner on a page that opens people. A level past that point
 * would open a drawer with nothing true to fill it.
 */
export function parseActivityStack(
	raw: string[] | undefined,
	kinds: typeof PUBLIC_ACTIVITY_LEVEL_KINDS,
): ActivityStackEntry[];
export function parseActivityStack(
	raw: string[] | undefined,
	kinds: readonly ActivityLevel["kind"][],
): WorkStackEntry[];
export function parseActivityStack(
	raw: string[] | undefined,
	kinds: readonly ActivityLevel["kind"][],
): WorkStackEntry[] {
	const entries: WorkStackEntry[] = [];
	const owners = new Set<string>();
	let person: string | undefined;
	for (const level of parseDetailStack(raw, kinds)) {
		if (level.kind === "item") {
			// Following a link from the drawer opens the item's page.
			if (WORK_ITEM_ID.test(level.id)) {
				entries.push({ kind: "item", id: level.id, target: { kind: "item", itemId: level.id } });
			}
			break;
		}
		const target = levelTarget(level, person);
		const owner = level.kind === "person" ? "person" : `activity:${person ?? ""}`;
		const ownerless =
			target?.kind === "activity" && person === undefined && kinds.includes("person");
		if (target === undefined || ownerless || owners.has(owner)) {
			break;
		}
		owners.add(owner);
		if (target.kind === "person") {
			person = target.login;
		}
		entries.push({ ...level, target });
	}
	return entries;
}

function levelTarget(
	level: ActivityLevel,
	person: string | undefined,
): ActivityLevelTarget | undefined {
	if (level.kind === "person") {
		return { kind: "person", login: level.id };
	}
	return isActivityCategory(level.id)
		? { kind: "activity", category: level.id, person }
		: undefined;
}

function isActivityCategory(value: string): value is ActivityCategory {
	return ACTIVITY_CATEGORIES.some((category) => category === value);
}

/** A day of a custom range, as the calendar offers them; any other day drops to the preset. */
const customDay = z.iso
	.date()
	.refine((day) => day >= toDayParam(EARLIEST_CUSTOM_DAY) && day <= toDayParam(new Date()))
	.optional()
	.catch(undefined);

/**
 * The period every activity page counts: a preset, `?range=1y`, or the days of a custom range,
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

/** Public people open only their published code change, review and issue details. */
export const PUBLIC_ACTIVITY_LEVEL_KINDS = ["person", "activity"] as const;

export function parsePublicActivityStack(raw: string[] | undefined): ActivityStackEntry[] {
	const stack = parseActivityStack(raw, PUBLIC_ACTIVITY_LEVEL_KINDS);
	const unsupported = stack.findIndex(
		({ target }) => target.kind === "activity" && target.category === "comments",
	);
	return unsupported === -1 ? stack : stack.slice(0, unsupported);
}

export const publicActivitySearchSchema = peopleSearchSchema.extend({
	...detailStackSchema(PUBLIC_ACTIVITY_LEVEL_KINDS).shape,
	// The public page has no column for the last work.
	sort: z
		.enum(PEOPLE_SORTS)
		.refine((sort): boolean => sort !== "last-work")
		.default("contributions")
		.catch("contributions"),
});

export const PUBLIC_ACTIVITY_SEARCH_DEFAULTS = publicActivitySearchSchema.parse({});

export type PublicActivitySearch = z.infer<typeof publicActivitySearchSchema>;

/** The Workspace tab of Work adds a team, by its slug: `?team=core&repo=acme/api&sort=reviews`. */
const workspaceActivityFilterSchema = peopleSearchSchema.extend({
	// Both views open by item. The workspace also lists people and Yours lists open work.
	list: z.enum(["timeline", "trends", "people", "open"]).default("timeline").catch("timeline"),
	// Members have the weeks in a person's level, not as a column.
	sort: z
		.enum(PEOPLE_SORTS)
		.refine((sort): boolean => sort !== "active-weeks")
		.default("last-work")
		.catch("last-work"),
	// The default parser reads `team=2024` as a number; a slug is text either way.
	team: z.coerce.string().min(1).optional().catch(undefined),
});

export const WORK_SEARCH_DEFAULTS = workspaceActivityFilterSchema.parse({});

/** Work reads its two tabs from one address: `?view=yours` is the reader's own. */
export const workSearchSchema = workspaceActivityFilterSchema.extend({
	view: pageViewSchema,
	// An invalid source must fail the route's connection lookup. Absence would widen the read.
	source: z.coerce.string().min(1).max(128).optional().catch(""),
	...detailStackSchema(WORKSPACE_ACTIVITY_LEVEL_KINDS).shape,
});

export type WorkSearch = z.infer<typeof workSearchSchema>;
export type WorkspaceActivityView = Exclude<WorkSearch["list"], "open">;
export type PersonalActivityView = Exclude<WorkSearch["list"], "people">;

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
