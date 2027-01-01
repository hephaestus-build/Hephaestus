import { definitionFor } from "@/components/patterns/status/status-def";
import { capitalise } from "@/lib/text";
import {
	isActor,
	ownName,
	type ContextEnd,
	type ContextWords,
	type RelationWords,
} from "./context";

/** The relation types that two tools or more have, each read from both of its ends. */
const RELATION_DEFS = {
	contained_in: { group: "structure", from: "In", to: "Contains" },
	child_of: { group: "structure", from: "Part of", to: "Has part" },
	closes: { group: "work", from: "Closes", to: "Closed by" },
	blocks: { group: "work", from: "Blocks", to: "Blocked by" },
	duplicates: { group: "work", from: "Duplicate of", to: "Duplicated by" },
	related_to: { group: "work", from: "Related to", to: "Related to" },
	stacked_on: { group: "work", from: "Stacked on", to: "Base of" },
	includes: { group: "work", from: "Includes", to: "Included in" },
	changes: { group: "work", from: "Changes", to: "Changed by" },
	tests: { group: "work", from: "Tests", to: "Tested by" },
	planned_in: { group: "planning", from: "Planned in", to: "Plans" },
	replies_to: { group: "conversation", from: "Replies to", to: "Answered by" },
	about: { group: "conversation", from: "About", to: "Discussed in" },
	mentions: { group: "content", from: "Mentions", to: "Mentioned in" },
	quotes: { group: "content", from: "Quotes", to: "Quoted in" },
	author_of: { group: "people", from: "Author of", to: "Author" },
	assigned_to: { group: "people", from: "Assignee", to: "Assigned" },
	requested_from: { group: "people", from: "Reviewer", to: "Asked to review" },
	participates_in: { group: "people", from: "Takes part in", to: "Participant" },
	member_of: { group: "people", from: "Member of", to: "Member" },
} as const satisfies Record<string, RelationWords>;

/**
 * A type that neither the tool nor the common list names keeps its own name, read from its start.
 * Nobody knows its words from the other end, so `to` is absent and the row says so.
 * Nobody knows its group either: it is a relation with people when its other end is somebody.
 */
export function relationWords(
	type: string,
	other: ContextEnd,
	words?: ContextWords,
): Omit<RelationWords, "to"> & { to?: string } {
	const common = definitionFor<RelationWords, undefined>(RELATION_DEFS, type, undefined);
	const native = definitionFor<Partial<RelationWords>, undefined>(
		words?.relations ?? {},
		type,
		undefined,
	);
	return {
		group: native?.group ?? common?.group ?? (isActor(other) ? "people" : "work"),
		from: native?.from ?? common?.from ?? capitalise(ownName(type)),
		to: native?.to ?? common?.to,
	};
}

/** The name of a field in words: `review_state` is "Review state". */
export function fieldLabel(name: string) {
	return capitalise(name.replaceAll("_", " "));
}
