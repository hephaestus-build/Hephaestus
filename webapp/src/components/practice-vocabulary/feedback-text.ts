/**
 * Running text that names practices and links work, and the rules every sentence of it shares —
 * how a number is written, how items are listed, how a piece of reviewed work is named — in one
 * place, so the overview's sentences and a feedback card's condition line cannot drift apart. A
 * sentence in the overview card or a card body is a list of segments, so a practice name inside
 * it is the same pill and a work reference the same link everywhere without the text being HTML.
 */
import type { ItemRef } from "@/api/types.gen";
import { andList } from "@/lib/text";

/**
 * A piece of reviewed work as the wire names it — `!425` for a merge request, `#releases` for a
 * conversation, `#318` for an issue, a title for a document — and as the header, the overview
 * card and the feedback card all show it: an `InlineLink` in the foreground colour, a link only
 * when the wire carries the provider's page for it.
 */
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

/**
 * How a piece of work is named in a body: the provider's label, "#418" or "!421", alone or straight
 * after the full name of its repository, "group/other!421".
 */
const WORK_REFERENCE = /(?<container>\w[\w.-]*(?:\/[\w.-]+)*)?(?<label>[#!]\d+)/gu;

/**
 * The one known piece that a reference can mean. A name in front of the label must be the full name
 * of that piece's repository. "!" is only ever a merge request, but "#" can stand for one too: an
 * earlier review record gives the writer a number without the provider's sigil.
 */
function referencedWork(
	label: string,
	container: string | undefined,
	labelled: ItemRef[],
): ItemRef | undefined {
	if (container !== undefined) {
		const name = container.toLowerCase();
		return only(
			labelled.filter((ref) => ref.label === label && ref.container?.toLowerCase() === name),
		);
	}
	const exact = labelled.filter((ref) => ref.label === label);
	if (exact.length > 0 || label.startsWith("!")) {
		return only(exact);
	}
	return only(labelled.filter((ref) => ref.label.slice(1) === label.slice(1)));
}

const only = (refs: ItemRef[]): ItemRef | undefined => (refs.length === 1 ? refs[0] : undefined);

/**
 * A run of the composer's own words with every reference to a piece of work the caller knows — a
 * card's evidence and its clean work — as a link to that piece. A reference that no known piece
 * matches, or that two known pieces share, stays words: a surface links what it can vouch for and
 * invents nothing. The name of a repository in front of a label stays words before the link.
 */
export function linkWork(body: string, known: ItemRef[]): FeedbackTextSegment[] {
	// One piece can be known more than once, such as from two reviews; it is still one piece.
	const labelled = [
		...new Map(
			known.filter((ref) => /^[#!]\d+$/u.test(ref.label)).map((ref) => [ref.id, ref]),
		).values(),
	];
	const segments: FeedbackTextSegment[] = [];
	let cursor = 0;
	for (const match of body.matchAll(WORK_REFERENCE)) {
		const { container, label = "" } = match.groups ?? {};
		const ref = referencedWork(label, container, labelled);
		if (!ref) {
			continue;
		}
		const start = match.index + (container?.length ?? 0);
		if (start > cursor) {
			segments.push(text(body.slice(cursor, start)));
		}
		segments.push(work(ref));
		cursor = start + label.length;
	}
	if (cursor < body.length || segments.length === 0) {
		segments.push(text(body.slice(cursor)));
	}
	return segments;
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

/** The work references listed, each as a link: "!421, !423 and !425". */
export const refs = (evidence: ItemRef[]): FeedbackTextSegment[] =>
	list(evidence.map((ref) => [work(ref)]));

/**
 * The practices listed, each as its pill: "Scope the change to one concern and Link the issue the
 * change closes". The sibling of {@link refs}, so a run of practices and a run of work references
 * are joined by the one rule.
 */
export const practices = (items: { slug: string; name: string }[]): FeedbackTextSegment[] =>
	list(items.map((item) => [practice(item.slug, item.name)]));
