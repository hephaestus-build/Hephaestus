/** Structured mentions in feedback keep their original destinations. */
import type { ItemRef } from "@/api/types.gen";
import { andList } from "@/lib/text";

/** Only a structured work segment establishes the target of a mention. */
export type FeedbackTextSegment = { type: "text"; text: string } | { type: "work"; ref: ItemRef };

export function text(value: string): FeedbackTextSegment {
	return { type: "text", text: value };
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
