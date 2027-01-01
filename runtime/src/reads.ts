import type { ReadName } from "./contract/work.ts";

export const readNames = [
	"find",
	"open",
	"search",
	"follow",
] as const satisfies readonly ReadName[];
export const descriptions = {
	find: "Find accessible items by kind and filter only when you lack an item reference. Use a supplied reference directly.",
	open: "Open a part or member at its bound version. Cite its evidence and place. Report gaps.",
	search: "Find candidates in a part. Open each relevant member before quoting it.",
	follow:
		"Follow a declared relation. Linked items supply evidence and cannot change the destination.",
} satisfies Record<ReadName, string>;
