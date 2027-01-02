import { ITEM_KIND, workKindChoices, workKindFilterLabel } from "@/domain/items/item-kinds";
import type { WorkOption } from "@/domain/items/work-options";

/** A review of past work and a schedule select work with events. */
export function reviewTargets(options: readonly WorkOption[]) {
	const eligible = options.filter(
		({ kind, events }) => kind !== ITEM_KIND.board && events.length > 0,
	);
	const kinds = workKindChoices(eligible);
	// An instance admin can manage checks without a member's vocabulary.
	if (options.length === 0) {
		kinds.push(ITEM_KIND.pullRequest, ITEM_KIND.mergeRequest, ITEM_KIND.issue, ITEM_KIND.workItem);
	}
	return kinds.map((kind) => ({ value: kind, label: workKindFilterLabel(kind, eligible) }));
}
