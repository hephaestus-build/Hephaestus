import type { WorkOption } from "@/api/types.gen";
import { ITEM_KIND, itemKindLabel } from "@/lib/item-kinds";

/** Dated batches select work with events. Only a schedule can also run repository scans. */
export function reviewTargets(options: readonly WorkOption[], mode: "past" | "schedule") {
	const kinds = new Set<string>();
	// An instance admin can manage checks without a member's vocabulary.
	if (options.length === 0) {
		kinds.add(ITEM_KIND.pullRequest);
		kinds.add(ITEM_KIND.issue);
		if (mode === "schedule") {
			kinds.add(ITEM_KIND.repository);
		}
	}
	for (const { kind, events } of options) {
		if (
			kind === ITEM_KIND.repository
				? mode === "schedule"
				: kind !== ITEM_KIND.board && events.length > 0
		) {
			kinds.add(kind);
		}
	}
	return [...kinds].map((kind) => ({ value: kind, label: itemKindLabel(kind, 2, options) }));
}
