import type { ItemRef } from "@/api/types.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { useWorkOptions } from "@/lib/work-provider-context";

/** An item review needs a role holder. The server checks who can request it when it pins the work. */
export function useReviewableWork() {
	const options = useWorkOptions();
	const kinds = options.filter((option) => option.roles.length > 0);
	function canRequest(item: ItemRef | undefined) {
		if (!item || item.removedAt !== undefined) {
			return false;
		}
		// Instance operators outside the workspace have no member work catalogue.
		return options.length === 0
			? REVIEWABLE_ON_DEMAND.has(item.kind)
			: kinds.some(
					(option) =>
						option.kind === item.kind &&
						(item.provider === undefined || option.provider === item.provider),
				);
	}
	return { kinds, canRequest };
}
