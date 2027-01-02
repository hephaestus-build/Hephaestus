import { getReviewAnswersOptions } from "@/api/@tanstack/react-query.gen";
import type {
	ActivityOutcome,
	GetWorkItemResponse,
	VisibleReference,
	WorkCheck,
} from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { ItemPartReview, ItemReview, type ItemReviewData } from "@/domain/items/ItemReview";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

import { answerSlots, itemAnswer } from "@/modules/reviews/history/answers/item-answers";
import { ItemAnswerEvidence } from "@/modules/reviews/history/answers/ItemAnswerEvidence";

interface Place {
	workspaceSlug: string;
	level: 2 | 3;
	partOnly: boolean;
}

/** The last review of one item, or only its evidence on the part of the item that is open. */
export function ItemReviewContainer({
	opened: { item, outcome, checks },
	...place
}: Place & { opened: Pick<GetWorkItemResponse, "item" | "outcome" | "checks"> }) {
	if (!outcome) {
		return null;
	}
	const { reference } = item;
	// The review of another person has counts only, so nothing more is read.
	return outcome.reviewedPerson ? (
		<Shown {...place} outcome={outcome} reference={reference} />
	) : (
		<OwnReview
			key={outcome.reviewId}
			{...place}
			outcome={outcome}
			reference={reference}
			checks={checks?.filter(({ checkId }) => outcome.checkIds.includes(checkId)) ?? []}
		/>
	);
}

interface ReviewProps extends Place {
	outcome: ActivityOutcome;
	reference: VisibleReference;
}

/** The answers are there at once. What they rest on follows, and stays away when its read fails. */
function OwnReview({ checks, ...review }: ReviewProps & { checks: readonly WorkCheck[] }) {
	const { workspaceSlug, outcome } = review;
	const read = useEvidenceRead(
		getReviewAnswersOptions({ path: { workspaceSlug, reviewId: outcome.reviewId } }),
	);
	const { criteria, findings } =
		read.status === "ready" ? read.data : { criteria: [], findings: [] };
	const recorded = criteria.flatMap((criterion) => criterion.checks);
	return (
		<Shown
			{...review}
			checks={checks.map((check) => {
				const record = recorded.find(({ id }) => id === check.checkId);
				return {
					...itemAnswer(check),
					evidence: record && (
						<ItemAnswerEvidence
							check={record}
							findings={findings.filter(
								({ state, explains }) => state === "ACTIVE" && explains.includes(record.id),
							)}
						/>
					),
				};
			})}
		/>
	);
}

function Shown({
	workspaceSlug,
	level,
	partOnly,
	outcome: { reviewId, recordedAt, reviewedPerson, counts },
	reference,
	checks,
}: ReviewProps & Pick<ItemReviewData, "checks">) {
	const review: ItemReviewData = {
		recordedAt,
		reviewedPerson,
		counts: answerSlots(counts),
		checks,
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
