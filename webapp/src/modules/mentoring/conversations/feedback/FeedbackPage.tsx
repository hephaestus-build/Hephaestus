import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FeedbackSection, type FeedbackSectionProps } from "@/domain/feedback/FeedbackSection";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import {
	OwnReviewReadiness,
	type OwnReviewReadinessProps,
} from "@/domain/reviews/OwnReviewReadiness";

export interface FeedbackPageProps {
	/** What starts a review of the reader's work and what prevents it. Absent until that read is in. */
	readiness?: Omit<OwnReviewReadinessProps, "reviewed">;
	/** The reader's feedback cards. The route builds each card. */
	feedback: Omit<FeedbackSectionProps, "title" | "foldAfter" | "firstRun">;
}

/** Mentoring: Feedback. The same cards as on the profile, without what the profile adds to them. */
export function FeedbackPage({ readiness, feedback }: FeedbackPageProps) {
	// Only a finished read can say that the reader has no feedback yet.
	const reviewed =
		feedback.state.status !== "ready" ||
		feedback.cards.open.length + feedback.cards.resolved.length > 0;
	return (
		<PageLayout>
			<PageHeader
				title={entryLabel("your-feedback")}
				description="Read what Hephaestus found in your recent work, and answer it."
			/>
			{readiness && <OwnReviewReadiness {...readiness} reviewed={reviewed} />}
			<FeedbackSection {...feedback} title="From Hephaestus" />
		</PageLayout>
	);
}
