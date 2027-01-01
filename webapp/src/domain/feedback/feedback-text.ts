/** Structured mentions in feedback and practice summaries keep their original destinations. */
import type { ItemRef } from "@/api/types.gen";
import { andList } from "@/lib/text";

/** Only a structured work segment establishes the target of a mention. */
export type FeedbackTextSegment =
	| { type: "text"; text: string }
	| { type: "practice"; slug: string; name: string }
	| { type: "group"; slug: string; name: string }
	| { type: "work"; ref: ItemRef };

export function text(value: string): FeedbackTextSegment {
	return { type: "text", text: value };
}

export function practice(slug: string, name: string): FeedbackTextSegment {
	return { type: "practice", slug, name };
}

/**
 * A practice group named inside a sentence: its own icon and colour, the way a feedback card's
 * head names the group it sits in, rather than the words a practice pill's absence reads as. The
 * icon and the colour are the workspace's, so the segment carries only the slug to look them up
 * by and the name to show.
 */
export function group(slug: string, name: string): FeedbackTextSegment {
	return { type: "group", slug, name };
}

export function work(ref: ItemRef): FeedbackTextSegment {
	return { type: "work", ref };
}

const WORDS = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"];

/** A number as the prose writes it: a word below ten, a digit from ten. */
export const spell = (n: number, digits = n >= 10): string =>
	digits ? String(n) : (WORDS[n] ?? String(n));

/**
 * `count(2, "practice", "practices")` is "two practices"; from ten the count is a digit. A clause
 * holding two counts passes `digits` for both, so "16 practices and three groups" cannot happen.
 */
export function count(n: number, one: string, many: string, digits = n >= 10): string {
	return `${spell(n, digits)} ${n === 1 ? one : many}`;
}

/**
 * Several counts in one clause, written under one rule: the clause goes to digits as soon as any
 * of its counts does, so "16 practices and three groups" cannot happen. Each caller joins the
 * pieces the way its own sentence reads — "16 practices in 5 groups" in the profile header, "three
 * practices and one group" in the overview.
 */
export function countsTogether(
	items: readonly { n: number; one: string; many: string }[],
): string[] {
	const digits = items.some((item) => item.n >= 10);
	return items.map((item) => count(item.n, item.one, item.many, digits));
}

/** "A", "A and B", "A, B and C", each item keeping its own segments. */
export function list(items: FeedbackTextSegment[][]): FeedbackTextSegment[] {
	// The formatter places the items by index, so each element part names the item it stands for.
	return andList
		.formatToParts(items.map((_, index) => String(index)))
		.flatMap((part) =>
			part.type === "element" ? (items[Number(part.value)] ?? []) : [text(part.value)],
		);
}

/** Keep the structured references with the sentence so the renderer can disambiguate them. */
export const refs = (evidence: ItemRef[]): FeedbackTextSegment[] =>
	list(evidence.map((ref) => [work(ref)]));

/**
 * The practices listed, each as its pill: "Scope the change to one concern and Link the issue the
 * change closes". The sibling of {@link refs}, so a run of practices and a run of work references
 * are joined by the one rule.
 */
export const practices = (items: { slug: string; name: string }[]): FeedbackTextSegment[] =>
	list(items.map((item) => [practice(item.slug, item.name)]));
