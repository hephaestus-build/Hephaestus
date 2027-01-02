import type { ItemPartsGap } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { refKey, type ProviderReference, type Visible } from "@/domain/items/item-reference";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

/** Who states a relation: the tool itself, or words that somebody wrote. */
type Origin = "PROVIDER" | "TEXT";

/** One end of a relation, and what an event is about: an item, a part inside it, or an actor. */
export interface ContextEnd {
	reference: ProviderReference;
	/** The part inside the item, by the type and the key that the tool gives it. */
	part?: { type: string; key: string };
}

/** A typed, directed connection of two ends. Its fields belong to the connection, not to an end. */
export interface ContextRelation {
	from: ContextEnd;
	type: string;
	to: ContextEnd;
	fields: Readonly<Record<string, string>>;
	origin: Origin;
}

/** One side of a change: words, an actor or an item. A value can be left out, for example when it is too long. */
export type ChangeSide = { text: string } | { reference: ProviderReference } | { omitted: string };

/** What an event changed in one field. An added value has no old side, and a removed one no new side. */
export interface EventChange {
	field: string;
	old?: ChangeSide;
	new?: ChangeSide;
}

/** Something that happened. It never changes afterwards. */
export interface ContextEvent {
	id: string;
	type: string;
	/** The moment at the tool, or the two reads between which Hephaestus found it. */
	time: Date | { after: Date; before: Date };
	about: ContextEnd;
	/** Absent when the tool does not say who did it. */
	actor?: ProviderReference;
	changes: readonly EventChange[];
}

/** Since when Hephaestus follows a piece of work. It never says that a history is complete. */
export interface Coverage {
	followedSince: Date;
	/** The times in which Hephaestus did not follow it. An open gap has no end. */
	gaps?: readonly { from: Date; until?: Date }[];
}

/**
 * Why a read returned less than was asked for, in one sentence for each reason.
 * Nothing may be concluded from what is missing. "Deleted" and "no access" stay one sentence.
 */
const MISSING_DEFS = {
	UNAVAILABLE: "Part of this is deleted or not open to you.",
	UNRESOLVED: "Part of this names something that Hephaestus did not find.",
	REFUSED: "The tool refused to give part of this.",
	TOO_LARGE: "This is too large to show whole.",
	UNSUPPORTED: "The tool does not give this.",
	INCOMPLETE: "Hephaestus has not read all of this yet.",
} as const satisfies Record<ItemPartsGap, string>;

/** A newer server can name a reason that this build does not know. */
export function missingText(reason: string) {
	return definitionFor(MISSING_DEFS, reason, "Part of this could not be read.");
}

export const RELATION_GROUPS = [
	"structure",
	"work",
	"planning",
	"conversation",
	"content",
	"people",
] as const;
type RelationGroup = (typeof RELATION_GROUPS)[number];

/** How a row names a relation, read from each of its two ends. */
export interface RelationWords {
	group: RelationGroup;
	/** On the page of the end that the relation starts from: "Closes". */
	from: string;
	/** On the page of the end that it points to: "Closed by". */
	to: string;
}

export interface EventWords {
	/** What happened, as a line of the history names it. */
	label: string;
	icon: Glyph;
}

/**
 * What one tool has, in its own words. A common type keeps its key and can take the word of the tool.
 * A type without a common name is keyed `<tool>.<name>` and names both of its ends.
 */
export interface ContextWords {
	relations: Readonly<Record<`${string}.${string}`, RelationWords>> &
		Readonly<Record<string, Partial<RelationWords>>>;
	events: Readonly<Record<string, EventWords>>;
	/** A part type, as the tool names one of them: `comment` is "message" in Slack. */
	parts?: Readonly<Record<string, string>>;
}

/** The words of a tool by its provider code. Undefined for a tool that declares none. */
export type WordsFor = (provider: string) => ContextWords | undefined;

/** An end speaks in the words of its own tool. An end that the reader cannot see has none. */
export function wordsOf(end: ContextEnd, wordsFor?: WordsFor) {
	return isVisibleReference(end.reference) ? wordsFor?.(end.reference.origin.provider) : undefined;
}

/**
 * The tool at the start of a relation names it.
 * When the reader cannot see the start, its tool is not known, and the tool of this work names it.
 */
export function statedIn(relation: ContextRelation, here: Visible, wordsFor?: WordsFor) {
	return wordsOf(relation.from, wordsFor) ?? wordsFor?.(here.origin.provider);
}

// A reference has no other sign that it is somebody and not a piece of work.
const ACTOR_KINDS = new Set(["person", "account", "team"]);

/** A person, an account or a team that the reader can see. */
export function isActor(end: ContextEnd) {
	return isVisibleReference(end.reference) && ACTOR_KINDS.has(end.reference.kind);
}

/** The words of a type that nobody named: its key without the tool. */
export function ownName(type: string) {
	return type.slice(type.indexOf(".") + 1).replaceAll(/[._]/gu, " ");
}

/** The common part types, as a row names one of them. */
const PART_DEFS: Readonly<Record<string, string>> = {
	comment: "comment",
	thread: "thread",
	review: "review",
	commit: "commit",
	changed_file: "changed file",
	file: "file",
	attachment: "attachment",
	ci_job: "CI job",
};

/** A part type that neither the tool nor the common list names keeps its own name. */
function partName(type: string, words?: ContextWords) {
	return (
		definitionFor(words?.parts ?? {}, type, undefined) ??
		definitionFor(PART_DEFS, type, ownName(type))
	);
}

/** Where in a piece of work something is: "the text", "a comment", "an attachment". */
export function partPhrase(type: string, words?: ContextWords) {
	if (type === "text") {
		return "the text";
	}
	const name = partName(type, words);
	return `${/^[aeiou]/iu.test(name) ? "an" : "a"} ${name}`;
}

/** The same thing at the tool, whichever read returned it. */
export function sameEnd(end: ContextEnd, here: Visible) {
	return isVisibleReference(end.reference) && refKey(end.reference) === refKey(here);
}
