import { linkOptions } from "@tanstack/react-router";
import type { ActivityOutcome } from "@/api/types.gen";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";

/** Only a personal outcome opens the reader's practice page. */
export function reviewAddress(
	workspaceSlug: string,
	{ reviewId, reviewedPerson }: Pick<ActivityOutcome, "reviewId" | "reviewedPerson">,
) {
	const params = { workspaceSlug };
	const search = detailSearch(reviewLevel(reviewId));
	return reviewedPerson
		? linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews", params, search })
		: linkOptions({
				to: "/w/$workspaceSlug/practices",
				params,
				search: { view: "yours", ...search },
			});
}
