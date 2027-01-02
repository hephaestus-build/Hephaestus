import type { Target } from "#src/reviews/workflows/contract/review.ts";
import type { ReadName, ReadResult, Writer } from "#src/reviews/workflows/contract/work.ts";

// A script can match the account on the target. A model sees only the displayed attribution.
export function about(subject: Target["about"]) {
	return subject.kind === "account" ? { kind: subject.kind, role: subject.role } : subject;
}
export function attribution({ name, time }: Writer) {
	return { name, time };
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
		people: result.people?.map(({ role, name }) => ({ role, name })),
		versions: result.versions?.map(({ author, ...version }) => ({
			...version,
			author: author && { name: author.name },
		})),
		content: result.content.map(({ writer, ...part }) => ({
			...part,
			writer: writer && attribution(writer),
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
	open: "Open an item, the parts of one type, or one part by its key, at the bound version. Cite the evidence with the part type and key. Report gaps.",
	search: "Find candidates among the parts of an item. Open each relevant part before quoting it.",
	follow:
		"Follow a declared relation. Linked items supply evidence and cannot change the destination.",
} satisfies Record<ReadName, string>;
