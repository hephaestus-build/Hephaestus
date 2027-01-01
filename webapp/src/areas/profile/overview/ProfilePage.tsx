import type { ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

import { DevelopmentAreas, type DevelopmentAreasProps } from "./DevelopmentAreas";
import { InFocus, type InFocusProps } from "./InFocus";

export interface ProfilePageProps {
	/**
	 * The first section: the reader's feedback cards (`FeedbackFromHephaestus`). Mentoring owns the
	 * cards, so the route gives the section.
	 */
	feedback: ReactNode;
	/** What the reader chose to work on. */
	focus: InFocusProps;
	/** Every competency with what reviews say about the reader's work. */
	areas: DevelopmentAreasProps;
}

/**
 * The reader's own page about their learning. Each section loads and fails alone, because each
 * reads another part of the product: a failed read of the competencies leaves the feedback in view.
 */
export function ProfilePage({ feedback, focus, areas }: ProfilePageProps) {
	return (
		<PageLayout>
			<PageHeader
				title="Profile"
				description="Feedback from Hephaestus, what you chose to work on, and what reviews say about your work in each competency."
			/>
			{feedback}
			<InFocus {...focus} />
			<DevelopmentAreas {...areas} />
		</PageLayout>
	);
}
