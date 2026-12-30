import {
	type DetailStackEntry,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";

/**
 * The levels a work page opens over itself, the same on Work, People, a place and the public page:
 * page → place or person → (list →) item → part → result. A page passes the kinds it can render.
 */
export const WORK_LEVEL_KINDS = [
	"place",
	"person",
	"list",
	"activity",
	"item",
	"part",
	"result",
] as const;

export type WorkLevelKind = (typeof WORK_LEVEL_KINDS)[number];

export type WorkLevel<TKind extends WorkLevelKind = WorkLevelKind> = DetailStackEntry<TKind>;

/** An organization, group, team, repository, project, channel or collection, by its place key. */
export function placeLevel(key: string): WorkLevel<"place"> {
	return { kind: "place", id: key };
}

/** A person or an unlinked account, by the key the people list gives it. */
export function personLevel(key: string): WorkLevel<"person"> {
	return { kind: "person", id: key };
}

/** The items behind a number or a mark of a picture, by the query that made it. */
export function listLevel(query: string): WorkLevel<"list"> {
	return { kind: "list", id: query };
}

/** One category of a person's work: the short form of a list that Work already uses. */
export function activityLevel(category: string): WorkLevel<"activity"> {
	return { kind: "activity", id: category };
}

export function itemLevel(id: string): WorkLevel<"item"> {
	return { kind: "item", id };
}

/**
 * The exact place inside the item behind it: a file and line, a message, a passage, a sticky. The
 * tool writes the anchor and reads it back; it can hold colons and slashes.
 */
export function partLevel(anchor: string): WorkLevel<"part"> {
	return { kind: "part", id: anchor };
}

/** What Hephaestus found on the item or part behind it. */
export function resultLevel(id: string): WorkLevel<"result"> {
	return { kind: "result", id };
}

/** The nearest level of each kind behind a level, so a part knows its item and an item its person. */
export type WorkLevelContext = Partial<Record<WorkLevelKind, string>>;

export function levelContextAt(stack: readonly WorkLevel[], depth: number): WorkLevelContext {
	const context: WorkLevelContext = {};
	for (const { kind, id } of stack.slice(0, depth)) {
		context[kind] = id;
	}
	return context;
}

/** A part and a result say something about an item, so an address without that item opens neither. */
const NEEDS_ITEM = new Set<WorkLevelKind>(["part", "result"]);

/**
 * The levels the address opens, up to the first one that it could not have reached by a link: a
 * part or a result without its item, or a level the page refuses, such as an id it cannot read.
 * A level past that point would open a drawer with nothing true to fill it.
 */
export function parseWorkLevels<TKind extends WorkLevelKind>(
	raw: string[] | undefined,
	kinds: readonly TKind[],
	accepts: (level: WorkLevel<TKind>, context: WorkLevelContext) => boolean = () => true,
): WorkLevel<TKind>[] {
	const levels: WorkLevel<TKind>[] = [];
	for (const level of parseDetailStack(raw, kinds)) {
		const context = levelContextAt(levels, levels.length);
		if ((NEEDS_ITEM.has(level.kind) && context.item === undefined) || !accepts(level, context)) {
			break;
		}
		levels.push(level);
	}
	return levels;
}
