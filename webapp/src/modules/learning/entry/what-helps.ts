import type {
	CatalogRef,
	LearningContent,
	LearningType,
	ManagedLearningEntry,
} from "@/api/types.gen";

/** An entry helps only with an entry of a lower step, so a circle of links cannot exist. */
const STEP: Partial<Record<string, number>> = {
	COMPETENCY: 0,
	LEARNING_OUTCOME: 1,
	ACTIVITY: 2,
	PRACTICE: 3,
	GUIDE: 4,
	EXAMPLE: 4,
	CASE: 4,
} satisfies Record<LearningType, number>;

/** Whether the server takes a link from one type to the other. */
export function canHelpWith(helper: string, target: string): boolean {
	const from = STEP[helper];
	const to = STEP[target];
	return from !== undefined && to !== undefined && from > to;
}

/** The entry cannot help with anything: it is a competency, or of a type that this build does not know. */
export const helpsWithNothing = (type: string) => !canHelpWith(type, "COMPETENCY");

/** Nothing can help with the entry. */
export const needsNoHelp = (type: string) => !canHelpWith("GUIDE", type);

/** The choices for a link, in the order of `entries`. What is chosen stays, also in a type that the server added. */
export function linkChoices(
	entry: ManagedLearningEntry,
	side: "helpsWith" | "helpedBy",
	entries: readonly ManagedLearningEntry[],
): ManagedLearningEntry[] {
	const chosen = new Set(entry[side].map(({ key }) => key));
	return entries.filter(
		(other) =>
			chosen.has(other.key) ||
			(other.key !== entry.key &&
				(side === "helpsWith"
					? canHelpWith(entry.type, other.type)
					: canHelpWith(other.type, entry.type))),
	);
}

/** The server takes an entry that the workspace does not have, unless its key is in use. */
export const canTake = (entry: Pick<CatalogRef, "taken" | "keyInUse">) =>
	!entry.taken && !entry.keyInUse;

/** Everything in the catalog that helps with the entry, step by step, without the entry itself. */
export function helpersOf<T extends { key: string; helpedBy: readonly Pick<CatalogRef, "key">[] }>(
	key: string,
	items: readonly T[],
): T[] {
	const byKey = new Map(items.map((item) => [item.key, item]));
	const found = new Map<string, T>();
	const visit = (of: string) => {
		for (const ref of byKey.get(of)?.helpedBy ?? []) {
			const helper = byKey.get(ref.key);
			if (helper !== undefined && helper.key !== key && !found.has(helper.key)) {
				found.set(helper.key, helper);
				visit(helper.key);
			}
		}
	};
	visit(key);
	return [...found.values()];
}

const NO_TEXT: Omit<LearningContent, "name" | "summary"> = {
	page: null,
	pictures: [],
	doneWhen: null,
	minutes: null,
	source: null,
	webAddress: null,
	place: null,
};

/** The text of a new entry. A resource always says where its words are, and it starts with a page. */
export function firstText(type: LearningType, name: string): LearningContent {
	const isResource = canHelpWith(type, "ACTIVITY");
	return { ...NO_TEXT, name, summary: "", source: isResource ? "PAGE" : null };
}
