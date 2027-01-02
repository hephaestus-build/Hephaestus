import type { ShownText } from "@/api/types.gen";
import { type ChangedFact, changedFacts } from "./text-facts";

export interface DiffLine {
	change: "SAME" | "OURS" | "NEW";
	text: string;
}

/** Lines in a row that both texts have and that the comparison does not show. */
export interface SkippedLines {
	change: "SKIPPED";
	count: number;
}

/**
 * The table of the longest common run has one cell for each pair of lines between the first and the
 * last difference. Above this size the two texts are not compared.
 */
const MAX_CELLS = 1_000_000;

/** The texts differ, and the part that differs is too long to compare line by line. */
export type TooLong = "TOO_LONG";

/** A last line break is no line of its own, and no text has no line. */
const linesOf = (text: string) => {
	const trimmed = text.trimEnd();
	return trimmed === "" ? [] : trimmed.split(/\r?\n/u);
};

const same = (text: string): DiffLine => ({ change: "SAME", text });

const replaced = (removed: readonly string[], added: readonly string[]): DiffLine[] => [
	...removed.map((text) => ({ change: "OURS" as const, text })),
	...added.map((text) => ({ change: "NEW" as const, text })),
];

/** Our lines and the new lines in one list. Where both differ, ours come first. */
export function lineDiff(ours: string, offered: string): DiffLine[] | TooLong {
	const before = linesOf(ours);
	const after = linesOf(offered);
	let start = 0;
	while (start < before.length && start < after.length && before[start] === after[start]) {
		start += 1;
	}
	let tail = 0;
	while (
		tail < before.length - start &&
		tail < after.length - start &&
		before.at(-1 - tail) === after.at(-1 - tail)
	) {
		tail += 1;
	}
	const middle = middleDiff(
		before.slice(start, before.length - tail),
		after.slice(start, after.length - tail),
	);
	return middle === "TOO_LONG"
		? middle
		: [
				...before.slice(0, start).map(same),
				...middle,
				...before.slice(before.length - tail).map(same),
			];
}

function middleDiff(before: readonly string[], after: readonly string[]): DiffLine[] | TooLong {
	if (before.length * after.length > MAX_CELLS) {
		return "TOO_LONG";
	}
	const width = after.length + 1;
	const common = new Uint16Array((before.length + 1) * width);
	const commonFrom = (row: number, column: number) => common[row * width + column] ?? 0;
	for (let row = before.length - 1; row >= 0; row -= 1) {
		for (let column = after.length - 1; column >= 0; column -= 1) {
			common[row * width + column] =
				before[row] === after[column]
					? commonFrom(row + 1, column + 1) + 1
					: Math.max(commonFrom(row + 1, column), commonFrom(row, column + 1));
		}
	}
	const lines: DiffLine[] = [];
	let removed: string[] = [];
	let added: string[] = [];
	let row = 0;
	let column = 0;
	while (row < before.length || column < after.length) {
		const ours = before[row];
		const theirs = after[column];
		if (ours !== undefined && ours === theirs) {
			lines.push(...replaced(removed, added), same(ours));
			removed = [];
			added = [];
			row += 1;
			column += 1;
		} else if (
			ours !== undefined &&
			(theirs === undefined || commonFrom(row + 1, column) >= commonFrom(row, column + 1))
		) {
			removed.push(ours);
			row += 1;
		} else if (theirs !== undefined) {
			added.push(theirs);
			column += 1;
		}
	}
	return [...lines, ...replaced(removed, added)];
}

/**
 * Keeps `context` lines around each difference and folds a longer run of equal lines into its
 * count. A run of one hidden line stays, because its count would take the same room.
 */
export function foldUnchanged(
	lines: readonly DiffLine[],
	context = 2,
): (DiffLine | SkippedLines)[] {
	const differs = lines.map((line) => line.change !== "SAME");
	const shown = lines.map((_line, index) =>
		differs.slice(Math.max(0, index - context), index + context + 1).includes(true),
	);
	const folded: (DiffLine | SkippedLines)[] = [];
	let hidden: DiffLine[] = [];
	const flush = () => {
		if (hidden.length === 1) {
			folded.push(...hidden);
		} else if (hidden.length > 1) {
			folded.push({ change: "SKIPPED", count: hidden.length });
		}
		hidden = [];
	};
	for (const [index, line] of lines.entries()) {
		if (shown[index] === true) {
			flush();
			folded.push(line);
		} else {
			hidden.push(line);
		}
	}
	flush();
	return folded;
}

export interface EntryTextDifference {
	name: boolean;
	summary: boolean;
	facts: ChangedFact[];
	/** Every line of both pages, or `null` if the pages have the same lines. */
	page: DiffLine[] | TooLong | null;
	/** File names. `changed`: both texts have the file, and its digest differs. */
	pictures: { added: string[]; removed: string[]; changed: string[] };
}

/** What the new text changes in ours. */
export function entryTextDifference(ours: ShownText, offered: ShownText): EntryTextDifference {
	const page = lineDiff(ours.page ?? "", offered.page ?? "");
	const oursByName = new Map(ours.pictures.map((picture) => [picture.fileName, picture.digest]));
	const offeredNames = new Set(offered.pictures.map((picture) => picture.fileName));
	return {
		name: ours.name !== offered.name,
		summary: ours.summary !== offered.summary,
		facts: changedFacts(ours, offered),
		page: page === "TOO_LONG" || page.some((line) => line.change !== "SAME") ? page : null,
		pictures: {
			added: offered.pictures
				.filter((picture) => !oursByName.has(picture.fileName))
				.map((picture) => picture.fileName),
			removed: ours.pictures
				.filter((picture) => !offeredNames.has(picture.fileName))
				.map((picture) => picture.fileName),
			changed: offered.pictures
				.filter(
					(picture) => (oursByName.get(picture.fileName) ?? picture.digest) !== picture.digest,
				)
				.map((picture) => picture.fileName),
		},
	};
}

/** The parts that differ, in the words of the page: "name", "summary", "page", "pictures". */
export function differingParts(difference: EntryTextDifference): string[] {
	const { added, removed, changed } = difference.pictures;
	return [
		...(difference.name ? ["name"] : []),
		...(difference.summary ? ["summary"] : []),
		...difference.facts.map(({ label }) => label.toLowerCase()),
		...(difference.page === null ? [] : ["page"]),
		...(added.length + removed.length + changed.length > 0 ? ["pictures"] : []),
	];
}
