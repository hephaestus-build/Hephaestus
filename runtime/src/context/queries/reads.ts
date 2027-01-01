import type { Target } from "#src/reviews/workflows/contract/review.ts";
import type { Byline, ReadName, ReadResult } from "#src/reviews/workflows/contract/work.ts";

// A script can match the account on the target. A model sees only the displayed attribution.
export function about(subject: Target["about"]) {
	return subject.kind === "account" ? { kind: subject.kind, role: subject.role } : subject;
}
export function attribution({ name, time, version }: Byline) {
	return { name, time, version };
}
export function readText(result: ReadResult<ReadName>) {
	if (result.state === "gap") {
		return JSON.stringify(result);
	}
	if (result.state === "candidates") {
		const { code: _, ...shown } = result;
		return JSON.stringify(shown);
	}
	const { told: _, code: __, ...shown } = result;
	return JSON.stringify({
		...shown,
		content: result.content.map(({ byline, ...part }) => ({
			...part,
			byline: byline && attribution(byline),
		})),
	});
}
export const readNames = [
	"find",
	"open",
	"search",
	"follow",
] as const satisfies readonly ReadName[];
export const descriptions = {
	find: "Find accessible items by kind and filter only when you lack an item reference. Use a supplied reference directly. If notSearched lists text the provider skipped, name it in your answer.",
	open: "Open a part or member at its bound version. Cite its evidence and place. Report gaps.",
	search: "Find candidates in a part. Open each relevant member before quoting it.",
	follow:
		"Follow a declared relation. Linked items supply evidence and cannot change the destination.",
} satisfies Record<ReadName, string>;
