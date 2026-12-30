import { ITEM_KIND, workKindChoices, workKindFilterLabel } from "@/lib/item-kinds";
import type { WorkOption } from "@/lib/work-options";

/** Dated batches select work with events. Only a schedule can also run repository scans. */
export function reviewTargets(options: readonly WorkOption[], mode: "past" | "schedule") {
	const eligible = options.filter(({ kind, events }) =>
		kind === ITEM_KIND.repository
			? mode === "schedule"
			: kind !== ITEM_KIND.board && events.length > 0,
	);
	const kinds = workKindChoices(eligible);
	// An instance admin can manage checks without a member's vocabulary.
	if (options.length === 0) {
		kinds.push(ITEM_KIND.pullRequest, ITEM_KIND.issue);
		if (mode === "schedule") {
			kinds.push(ITEM_KIND.repository);
		}
	}
	return kinds.map((kind) => ({ value: kind, label: workKindFilterLabel(kind, eligible) }));
}
