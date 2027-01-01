import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

import { DevelopmentAreas, type DevelopmentAreasProps } from "./DevelopmentAreas";
import { FeedbackFromHephaestus, type FeedbackFromHephaestusProps } from "./FeedbackFromHephaestus";
import { InFocus, type InFocusProps } from "./InFocus";

export interface ProfilePageProps {
	/** The reader's feedback cards. The route builds each card. */
	feedback: FeedbackFromHephaestusProps;
	/** What the reader chose to work on. The page gives it the questions of `areas`. */
	focus: Omit<InFocusProps, "questions">;
	/** Every competency with what reviews say about the reader's work. */
	areas: DevelopmentAreasProps;
}

/**
 * The reader's own page about their learning. Each section loads and fails alone, because each
 * reads another part of the product: a failed read of the competencies leaves the feedback in view.
 * The counts of a competency come from one read for both sections that show them.
 */
export function ProfilePage({ feedback, focus, areas }: ProfilePageProps) {
	const questions =
		areas.state.status === "ready"
			? new Map(areas.competencies.map((competency) => [competency.key, competency.questions]))
			: undefined;
	return (
		<PageLayout>
			<PageHeader
				title="Profile"
				description="Feedback from Hephaestus, what you chose to work on, and what reviews say about your work in each competency."
			/>
			<FeedbackFromHephaestus {...feedback} />
			<InFocus {...focus} questions={questions} />
			<DevelopmentAreas {...areas} />
		</PageLayout>
	);
}
