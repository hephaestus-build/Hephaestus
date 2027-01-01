import type { ProfileReview, CheckList, ReviewRef } from "@/api/types.gen";

type Check = Pick<CheckList, "practiceSlug" | "practiceName" | "summary"> & {
	problem?: string;
};

export function reviewExample(
	review: ReviewRef,
	checks: Check[],
	feedback: ProfileReview["feedback"] = [],
): ProfileReview {
	return {
		review,
		positionOnWork: 1,
		totalOnWork: 1,
		checks: checks.map(({ problem, ...check }, index) => ({
			...check,
			id: `10000000-${String(index).padStart(4, "0")}-4000-8000-${review.id.slice(-12)}`,
			reviewId: review.id,
			item: review.item,
			origin: review.origin,
			recordedAt: review.createdAt,
			currentness: "CURRENT",
			outcome: problem === undefined ? "MET" : "NOT_MET",
			severity: problem === undefined ? undefined : "MAJOR",
			problems:
				problem === undefined
					? []
					: [
							{
								id: `20000000-${String(index).padStart(4, "0")}-4000-8000-${review.id.slice(-12)}`,
								severity: "MAJOR",
								summary: problem,
							},
						],
		})),
		feedback,
	};
}

export const question = {
	practiceSlug: "asks-answerable-questions",
	practiceName: "Ask questions a teammate can answer",
	summary: "The question leaves out the attempted fix",
	problem: "The message says the retry failed but does not say which step you retried.",
};
