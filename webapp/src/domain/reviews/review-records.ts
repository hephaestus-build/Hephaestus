export const REVIEW_RECORD_LABELS = {
	review: "Review",
	feedback: "Feedback",
	item: "Work",
} as const;

export const reviewLevel = (reviewId: string) => ({
	kind: "review" as const,
	id: reviewId,
});
