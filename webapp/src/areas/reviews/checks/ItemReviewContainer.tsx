import type { GetWorkItemResponse } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { ItemPartReview, ItemReview, type ItemReviewData } from "@/domain/items/ItemReview";

import { ItemCheckContainer } from "./ItemCheckContainer";

/** The last review of one item, or only its evidence on the part of the item that is open. */
export function ItemReviewContainer({
	workspaceSlug,
	opened: { item, outcome, checks },
	level,
	partOnly,
}: {
	workspaceSlug: string;
	opened: Pick<GetWorkItemResponse, "item" | "outcome" | "checks">;
	level: 2 | 3;
	partOnly: boolean;
}) {
	if (!outcome) {
		return null;
	}
	const { reference } = item;
	const { reviewId, reviewedPerson } = outcome;
	const review: ItemReviewData = {
		recordedAt: outcome.recordedAt,
		counts: outcome.counts,
		reviewedPerson,
		checks: reviewedPerson
			? undefined
			: checks
					?.filter(({ checkId }) => outcome.checkIds.includes(checkId))
					.map((result) => ({
						...result,
						evidence: (
							<ItemCheckContainer
								workspaceSlug={workspaceSlug}
								result={result}
								reviewId={reviewId}
								itemId={item.id}
								reference={reference}
							/>
						),
					})),
		link: (
			<ReviewLink
				workspaceSlug={workspaceSlug}
				reviewId={reviewId}
				view={reviewedPerson ? "workspace" : undefined}
			/>
		),
	};
	return partOnly ? (
		<ItemPartReview review={review} reference={reference} />
	) : (
		<ItemReview review={review} level={level} reference={reference} />
	);
}
