import type { ItemParts } from "@/domain/integrations/contract/define-integration";

import type { WorkEvidence } from "@/api/types.gen";
import { ItemReview, type ItemReviewData } from "@/domain/items/ItemReview";
import {
	exampleAnswers,
	type ExampleCheck,
} from "@/modules/reviews/history/answers/item-answer-examples";
import { minutesBefore } from "@/stories/story-clock";

export const itemPageParts = {
	partLink: (anchor: string) => <a href={`#${encodeURI(anchor).replaceAll("#", "%23")}`} />,
} satisfies Pick<ItemParts, "partLink">;

/** A review as the page of an item gets it, from the answers that the server sends. */
export function exampleReview(
	checks: readonly ExampleCheck[],
	recordedAt = minutesBefore(18),
): ItemReviewData {
	return {
		recordedAt,
		link: <a href="#review" />,
		...exampleAnswers(checks, recordedAt),
	};
}

/** A place in the reviewed work that the reader can open. */
export function exampleEvidence(
	place: Omit<WorkEvidence, "kind" | "ofReviewedWork" | "open" | "quoteErased">,
): WorkEvidence {
	return { kind: "LOCATION", ofReviewedWork: true, open: true, quoteErased: false, ...place };
}

export const YES = { status: "ANSWERED", answer: "Yes", interpretation: "MET" } as const;
export const NO = { status: "ANSWERED", answer: "No", interpretation: "NOT_MET" } as const;

export function itemPageReview(
	{ reference, level }: Pick<ItemParts, "reference" | "level">,
	question: string,
	explanation: string,
	evidence?: WorkEvidence,
) {
	return (
		<ItemReview
			reference={reference}
			level={level}
			checkLink={(id) => <a href={`#check-${id}`} />}
			review={exampleReview([
				{ checkId: "10", question: "Does the description say what changed?", ...YES },
				{
					checkId: "11",
					question,
					...NO,
					explanation,
					evidence: evidence && [evidence],
				},
			])}
		/>
	);
}
