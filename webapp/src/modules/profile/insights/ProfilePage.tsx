import type { ReactNode } from "react";

import { DocLink } from "@/components/patterns/details/DocLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FeedbackSection, type FeedbackSectionProps } from "@/domain/feedback/FeedbackSection";
import { type OwnQuestion, type Reader, readerKey } from "@/domain/learning/question-status";
import {
	OwnReviewReadiness,
	type OwnReviewReadinessProps,
} from "@/domain/reviews/OwnReviewReadiness";

import { DevelopmentAreas, type DevelopmentAreasProps } from "./DevelopmentAreas";

export interface ProfilePageProps {
	/** What starts a review of the reader's work and what prevents it. Absent until that read is in. */
	readiness?: Omit<OwnReviewReadinessProps, "reviewed">;
	/** The reader's feedback cards. The route builds each card. */
	feedback: Omit<FeedbackSectionProps, "title" | "foldAfter" | "firstRun">;
	/** Draws what the reader chose to work on, with the questions of `areas` by the key of the outcome. */
	focus: (questions: ReadonlyMap<string, readonly OwnQuestion[]> | undefined) => ReactNode;
	/** Every competency with what reviews say about the reader's work. */
	areas: Omit<DevelopmentAreasProps, "reader">;
	/** Whose page this is. The page mounts again for another account or workspace. */
	reader: Reader;
}

/** Two more sections stand below the cards, so the newest cards show first. */
const FIRST_CARDS = 2;

/**
 * The reader's own page about their learning. Each section loads and fails alone, because each
 * reads another part of the product: a failed read of the competencies leaves the feedback in view.
 * The counts of an outcome come from one read for both sections that show them.
 */
export function ProfilePage({ readiness, feedback, focus, areas, reader }: ProfilePageProps) {
	const questions =
		areas.state.status === "ready"
			? new Map(
					areas.competencies
						.flatMap((competency) => [competency, ...competency.outcomes])
						.map((outcome) => [outcome.key, outcome.questions]),
				)
			: undefined;
	// Only two finished reads can say that no review found anything yet.
	const reviewed =
		feedback.state.status !== "ready" ||
		areas.state.status !== "ready" ||
		feedback.cards.open.length + feedback.cards.resolved.length > 0 ||
		(areas.other?.questions.length ?? 0) > 0 ||
		areas.competencies.some((competency) => competency.questions.length > 0);
	return (
		<PageLayout key={readerKey("me", reader)}>
			<PageHeader
				title="Profile"
				description={
					<div className="space-y-2">
						<p>
							Feedback from Hephaestus, what you chose to work on, and what reviews say about your
							work in each competency.
						</p>
						<p>
							Only you can open this page. Workspace admins can read the text of your feedback
							cards, and not your goals. <DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
						</p>
					</div>
				}
			/>
			{readiness && <OwnReviewReadiness {...readiness} reviewed={reviewed} />}
			<FeedbackSection {...feedback} title="From Hephaestus" foldAfter={FIRST_CARDS} />
			{focus(questions)}
			<DevelopmentAreas {...areas} reader={reader} />
		</PageLayout>
	);
}
