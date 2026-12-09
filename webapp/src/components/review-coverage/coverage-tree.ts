import { type TreeItemData, treeFromPaths } from "@/components/ui/tree";

import type { ReviewCoverageFile, ReviewPair } from "@tumaet/hephaestus-sdk/generated/types.gen";

/**
 * What became of the pairs under one row of the coverage tree. `WITHHELD` is the mark only when every
 * pair under the row was withheld: a withheld pair never counts as reviewed or as not reviewed.
 */
export type CoverageMark =
	| "PLANNED"
	| "REVIEWED"
	| "PARTLY_REVIEWED"
	| "NOT_REVIEWED"
	| "WITHHELD"
	| "UNKNOWN";

export interface NodeCoverage {
	mark: CoverageMark;
	/** Shown beside the mark, never folded into it. */
	withheld: number;
	reviewed: number;
	notReviewed: number;
	listed: number;
}

/** A practice's pair under a file, as the leaf the tree shows for it. */
export interface CoveragePairRow {
	path: string;
	practiceName: string;
	pair: ReviewPair;
}

export interface CoverageTree {
	items: TreeItemData[];
	/** Keyed by the item's `value`: a folder or file path, or `<path>#<practiceSlug>` for a pair. */
	coverage: ReadonlyMap<string, NodeCoverage>;
	pairs: ReadonlyMap<string, CoveragePairRow>;
}

/**
 * The mark of a set of pairs (REVIEWS-CONTRACT § Coverage by file). The mark is computed over the pairs
 * that were not withheld, and withheld pairs are counted apart: Planned while any pair is still listed,
 * Reviewed when every pair was judged or reused, Not reviewed when none was, and Partly reviewed
 * otherwise.
 */
export function coverageOf(pairs: readonly ReviewPair[]): NodeCoverage {
	let listed = 0;
	let reviewed = 0;
	let notReviewed = 0;
	let withheld = 0;
	let unknown = 0;
	for (const { status } of pairs) {
		// A status outside this build's type, from a newer server, counts toward nothing, so it never
		// reads as withheld or not reviewed; nor does a row with one read as wholly reviewed.
		switch (status) {
			case "LISTED": {
				listed += 1;
				break;
			}
			case "JUDGED":
			case "REUSED": {
				reviewed += 1;
				break;
			}
			case "NOT_REVIEWED": {
				notReviewed += 1;
				break;
			}
			case "WITHHELD": {
				withheld += 1;
				break;
			}
			default: {
				unknown += 1;
			}
		}
	}
	const mark = markOf(listed, reviewed, notReviewed, withheld);
	return {
		mark: mark === "REVIEWED" && unknown > 0 ? "PARTLY_REVIEWED" : mark,
		withheld,
		reviewed,
		notReviewed,
		listed,
	};
}

function markOf(
	listed: number,
	reviewed: number,
	notReviewed: number,
	withheld: number,
): CoverageMark {
	if (listed + reviewed + notReviewed === 0) {
		return withheld > 0 ? "WITHHELD" : "UNKNOWN";
	}
	if (listed > 0) {
		return "PLANNED";
	}
	if (notReviewed === 0) {
		return "REVIEWED";
	}
	return reviewed === 0 ? "NOT_REVIEWED" : "PARTLY_REVIEWED";
}

/**
 * The coverage tree of a review's files: folders and files from their paths, one leaf per practice
 * under each file, and each row's mark from every pair beneath it. A pair links to its observation only
 * when it has one the reader may open.
 */
export function coverageTree(
	files: readonly ReviewCoverageFile[],
	practiceName: (practiceSlug: string) => string,
	observationHref: (resultId: string) => string,
): CoverageTree {
	const pairsByPath = new Map(files.map((file) => [file.path, file.pairs]));
	const coverage = new Map<string, NodeCoverage>();
	const pairRows = new Map<string, CoveragePairRow>();

	function visit(item: TreeItemData): { item: TreeItemData; pairs: ReviewPair[] } {
		const filePairs = pairsByPath.get(item.value);
		if (item.children === undefined && filePairs !== undefined) {
			const children = filePairs.map((pair): TreeItemData => {
				const value = `${item.value}#${pair.practiceSlug}`;
				const name = practiceName(pair.practiceSlug);
				coverage.set(value, coverageOf([pair]));
				pairRows.set(value, { path: item.value, practiceName: name, pair });
				return pair.resultId === null
					? { value, label: name }
					: { value, label: name, href: observationHref(pair.resultId) };
			});
			coverage.set(item.value, coverageOf(filePairs));
			return { item: { ...item, children }, pairs: [...filePairs] };
		}
		const visited = (item.children ?? []).map(visit);
		const pairs = visited.flatMap((child) => child.pairs);
		coverage.set(item.value, coverageOf(pairs));
		return { item: { ...item, children: visited.map((child) => child.item) }, pairs };
	}

	const items = treeFromPaths(files.map((file) => file.path)).map((item) => visit(item).item);
	return { items, coverage, pairs: pairRows };
}
