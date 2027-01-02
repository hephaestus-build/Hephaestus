import { DocLink } from "@/components/patterns/details/DocLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { type Reader, readerKey } from "@/domain/learning/question-status";

import { DevelopmentAreas, type DevelopmentAreasProps } from "./DevelopmentAreas";
import { FeedbackFromHephaestus, type FeedbackFromHephaestusProps } from "./FeedbackFromHephaestus";
import { InFocus, type InFocusProps } from "./InFocus";

export interface ProfilePageProps {
	/** The reader's feedback cards. The route builds each card. */
	feedback: FeedbackFromHephaestusProps;
	/** What the reader chose to work on. The page gives it the questions of `areas`. */
	focus: Omit<InFocusProps, "questions">;
	/** Every competency with what reviews say about the reader's work. */
	areas: Omit<DevelopmentAreasProps, "reader">;
	/** Whose page this is. The page mounts again for another account or workspace. */
	reader: Reader;
}

/**
 * The reader's own page about their learning. Each section loads and fails alone, because each
 * reads another part of the product: a failed read of the competencies leaves the feedback in view.
 * The counts of an outcome come from one read for both sections that show them.
 */
export function ProfilePage({ feedback, focus, areas, reader }: ProfilePageProps) {
	const questions =
		areas.state.status === "ready"
			? new Map(
					areas.competencies
						.flatMap((competency) => [competency, ...competency.outcomes])
						.map((outcome) => [outcome.key, outcome.questions]),
				)
			: undefined;
	return (
		<PageLayout key={readerKey("me", reader)}>
			<PageHeader
				title="Profile"
				description={
					<>
						<p>
							Feedback from Hephaestus, what you chose to work on, and what reviews say about your
							work in each competency.
						</p>
						<p>
							Only you can open this page. Workspace admins can read the text of your feedback
							cards, and not your goals. <DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
						</p>
					</>
				}
			/>
			<FeedbackFromHephaestus {...feedback} />
			<InFocus {...focus} questions={questions} />
			<DevelopmentAreas {...areas} reader={reader} />
		</PageLayout>
	);
}
