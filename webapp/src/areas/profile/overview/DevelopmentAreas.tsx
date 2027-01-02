import { type ReactElement, useRef } from "react";

import { Section } from "@/components/patterns/page/Section";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

import {
	type CompetencyEvidence,
	CompetencyEvidenceList,
} from "@/domain/learning/CompetencyEvidence";
import type { OpenRow } from "@/domain/learning/CompetencyList";
import {
	countQuestionStatuses,
	distinctQuestions,
	type OwnQuestion,
	type Reader,
} from "@/domain/learning/question-status";
import { QuestionStatusSummary } from "@/domain/learning/QuestionStatusSummary";

export interface DevelopmentAreasProps {
	reader: Reader;
	/** Every competency of the workspace, with the reader's own questions. */
	competencies: readonly CompetencyEvidence<OwnQuestion>[];
	/** The questions that name no competency, and the link that opens them, without its text. */
	other?: { questions: readonly OwnQuestion[]; link: ReactElement };
	/** The link that opens a competency or a learning outcome, without its text. */
	entryLink: (key: string) => ReactElement;
	/** What is open over the page. */
	open?: OpenRow;
	state: LoadState;
}

/**
 * The third section of the Profile: every competency of the workspace with what reviews say about
 * the reader's own work. The ring counts each question once, also one that a competency and its
 * learning outcome share. A row opens with its questions, the Checks behind them and what to try.
 */
export function DevelopmentAreas({
	reader,
	competencies,
	other,
	entryLink,
	open,
	state,
}: DevelopmentAreasProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(heading);
	const questions = distinctQuestions([
		...competencies.flatMap((competency) => competency.questions),
		...(other?.questions ?? []),
	]);
	return (
		<Section
			size="lg"
			title="Development areas"
			description="What reviews say about your work, by competency. Open a competency or a learning outcome to see the Checks behind it and what you can try."
			headingRef={heading}
		>
			<div className="flex flex-col gap-4">
				{state.status === "loading" && (
					<QuestionStatusSummary label="" counts={{}} loading layout="fill" />
				)}
				{state.status === "ready" && questions.length > 0 && (
					<QuestionStatusSummary
						label={countOf(questions.length, "question", "questions")}
						counts={countQuestionStatuses(questions)}
						layout="fill"
					/>
				)}
				{state.status === "ready" && questions.length === 0 && competencies.length > 0 && (
					<p className="text-sm text-muted-foreground">
						No questions to show. A question appears under its competency when a review answers it
						for your work from the last 90 days.
					</p>
				)}
				<CompetencyEvidenceList
					scope="me"
					reader={reader}
					competencies={competencies}
					other={other}
					entryLink={entryLink}
					open={open}
					state={state}
					retryRef={retryRef}
				/>
			</div>
		</Section>
	);
}
