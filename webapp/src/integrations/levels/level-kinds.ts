import {
	type DetailStackEntry,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";

/**
 * The levels a page opens over itself, the same in every area. A level answers one question, and a
 * stack asks each question once, in this order: who or where (a place, a person, a list), what
 * (an item), where exactly (a part, or a result that has no part). A page passes the kinds it can
 * render.
 */
export const WORK_LEVEL_KINDS = [
	"place",
	"person",
	"list",
	"activity",
	"item",
	"part",
	"result",
	"review",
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

const ITEM_TYPE = /^[a-z_]+\.[a-z_]+$/u;

/**
 * One piece of work, by its id and by its type as the tools name it: `github.pull_request`. The
 * type says which tool reads the work. A link that does not know the type leaves it out.
 */
export function itemLevel(id: string, type?: string): WorkLevel<"item"> {
	return { kind: "item", id: type === undefined ? id : `${type}:${id}` };
}

/**
 * The work that the id of an item level names. Only a first part with the form of a type is one,
 * so an id with a colon and an address from before the types read back whole.
 */
export function itemOfLevel(levelId: string): { id: string; type?: string } {
	const colon = levelId.indexOf(":");
	const type = levelId.slice(0, Math.max(colon, 0));
	return ITEM_TYPE.test(type) ? { id: levelId.slice(colon + 1), type } : { id: levelId };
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

/**
 * One Hephaestus review of the item behind it, with its runs. A list of reviews opens it with no
 * item behind it: the review names its work itself.
 */
export function reviewLevel(id: string): WorkLevel<"review"> {
	return { kind: "review", id };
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

const CONTEXT = 0;
const WORK = 1;
const EXACT = 2;

const SLOT = {
	place: CONTEXT,
	person: CONTEXT,
	list: CONTEXT,
	activity: CONTEXT,
	item: WORK,
	part: EXACT,
	result: EXACT,
	review: EXACT,
} as const satisfies Record<WorkLevelKind, number>;

/**
 * The one context that may stand over another, by the kind it stands over: a person in a place is
 * another answer than the person or the place alone, and a category or a list narrows a person
 * the same way. No other two contexts stack, which is what keeps a stack at four levels.
 */
const NARROWS: Partial<Record<WorkLevelKind, WorkLevelKind>> = {
	person: "place",
	activity: "person",
	list: "person",
};

/** A part and a result are places in an item. A review is a thing of its own and can open without one. */
function needsItem(level: WorkLevel): boolean {
	return SLOT[level.kind] === EXACT && level.kind !== "review";
}

function sameLevel(a: WorkLevel, b: WorkLevel): boolean {
	return a.kind === b.kind && a.id === b.id;
}

/** The context that stays under a context link: only the one it narrows, and only from a context. */
function contextKept(stack: readonly WorkLevel[], level: WorkLevel): WorkLevel[] {
	const outer = stack[0];
	const fromContext = stack.every((entry) => SLOT[entry.kind] === CONTEXT);
	return outer !== undefined && fromContext && NARROWS[level.kind] === outer.kind ? [outer] : [];
}

export interface PlacedWorkLevel {
	stack: WorkLevel[];
	/**
	 * Whether the level opened over everything that was open. If not, it took the place of a level:
	 * a step of its own in history, so Back returns to what it replaced.
	 */
	pushed: boolean;
}

/**
 * The stack after a link to `level`. A level goes where its question is asked: levels that ask an
 * earlier question stay, and the level that asked the same one goes with everything over it. So an
 * issue linked from a pull request takes its place over the same list, and a person linked from a
 * pull request starts over as that person alone. A level already open is closed down to. A part or
 * a result with no item to belong to is not opened.
 */
export function placeWorkLevel(stack: readonly WorkLevel[], level: WorkLevel): PlacedWorkLevel {
	const open = stack.findIndex((entry) => sameLevel(entry, level));
	if (open !== -1) {
		return { stack: stack.slice(0, open + 1), pushed: false };
	}
	const slot = SLOT[level.kind];
	if (needsItem(level) && !stack.some((entry) => entry.kind === "item")) {
		return { stack: [...stack], pushed: false };
	}
	const kept =
		slot === CONTEXT ? contextKept(stack, level) : stack.filter((entry) => SLOT[entry.kind] < slot);
	return { stack: [...kept, level], pushed: kept.length === stack.length };
}

/** Whether a link could have put `level` over `levels`: see {@link placeWorkLevel}. */
function follows(levels: readonly WorkLevel[], level: WorkLevel): boolean {
	const under = levels.at(-1);
	if (under === undefined) {
		return !needsItem(level);
	}
	if (SLOT[level.kind] === SLOT[under.kind]) {
		return levels.length === 1 && NARROWS[level.kind] === under.kind;
	}
	return SLOT[level.kind] > SLOT[under.kind] && (!needsItem(level) || under.kind === "item");
}

/**
 * The levels the address opens, up to the first one that no link could have put there: a second
 * item, a part without its item, a place over a person, or a level the page refuses, such as an id
 * it cannot read. A level past that point would open a drawer with nothing true to fill it.
 */
export function parseWorkLevels<TKind extends WorkLevelKind>(
	raw: string[] | undefined,
	kinds: readonly TKind[],
	accepts: (level: WorkLevel<TKind>, context: WorkLevelContext) => boolean = () => true,
): WorkLevel<TKind>[] {
	const levels: WorkLevel<TKind>[] = [];
	for (const level of parseDetailStack(raw, kinds)) {
		if (!follows(levels, level) || !accepts(level, levelContextAt(levels, levels.length))) {
			break;
		}
		levels.push(level);
	}
	return levels;
}
