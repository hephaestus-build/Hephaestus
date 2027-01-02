import type { LearningContent, LearningSource } from "@/api/types.gen";
import { minutesText } from "./entry-words";

/** Where the words of a resource are, as the form offers it. */
export const SOURCE_WORDS = {
	PAGE: "A page written here",
	WEB: "On the web",
	ITEM: "In our work",
} satisfies Record<LearningSource, string>;

export type FactText = Pick<LearningContent, "doneWhen" | "minutes" | "source" | "webAddress">;

/** Each fact in the order of the form, and its value in a text or null. */
const FACTS: readonly { label: string; read: (text: FactText) => string | null }[] = [
	{ label: "Done when", read: ({ doneWhen }) => doneWhen },
	{ label: "Time", read: ({ minutes }) => (minutes === null ? null : minutesText(minutes)) },
	{ label: "Place", read: ({ source }) => (source === null ? null : SOURCE_WORDS[source]) },
	{ label: "Web address", read: ({ webAddress }) => webAddress },
];

/** What a text says outside its name, summary and page. */
export const factsOf = (text: FactText) =>
	FACTS.map(({ label, read }) => ({ label, value: read(text) })).filter(
		({ value }) => value !== null && value !== "",
	);

export interface ChangedFact {
	label: string;
	ours: string | null;
	offered: string | null;
}

export const changedFacts = (ours: FactText, offered: FactText): ChangedFact[] =>
	FACTS.map(({ label, read }) => ({ label, ours: read(ours), offered: read(offered) })).filter(
		(fact) => fact.ours !== fact.offered,
	);
