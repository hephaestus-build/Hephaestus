import { cn } from "cn";
import type { ReactNode } from "react";

import type { ReviewQuestion } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { type StatusDef, statusToneClass } from "@/components/patterns/status/status-def";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { NO_ANSWER_DEFS, optionDef } from "@/domain/reviews/check-answer";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

const MET = optionDef({ key: "met", label: "Met", interpretation: "MET" });
const PARTLY_MET = optionDef({
	key: "partlyMet",
	label: "Partly met",
	interpretation: "PARTLY_MET",
});
const NOT_MET = optionDef({ key: "notMet", label: "Not met", interpretation: "NOT_MET" });

const PLACEHOLDERS = 6;

export interface AskedQuestionsProps {
	state: PanelState<{ questions: readonly ReviewQuestion[] }>;
	/** The answers to one question. They mount when the reader unfolds it. */
	renderAnswers: (question: ReviewQuestion) => ReactNode;
}

/**
 * Each question that reviews asked, with how many pieces of work met it. A question unfolds to its
 * answers. Nothing is added up over them, because answers to different questions do not compare.
 */
export function AskedQuestions({ state, renderAnswers }: AskedQuestionsProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading questions…">
				<div aria-hidden className="flex flex-col gap-3">
					{Array.from({ length: PLACEHOLDERS }, (_, index) => (
						<Skeleton key={index} className="h-14 w-full" />
					))}
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert {...state} title="We could not load the questions" />;
	}
	if (state.questions.length === 0) {
		return (
			<EmptyState
				title="No Checks in this time"
				description="A question appears here when a review answers it about work that you can open."
			/>
		);
	}
	return (
		<Accordion multiple>
			{state.questions.map((question) => (
				<AccordionItem key={question.id} value={String(question.id)}>
					<AccordionTrigger headingLevel={2}>
						<span className="flex min-w-0 flex-1 flex-wrap items-center justify-between gap-x-4 gap-y-1.5">
							<span className="min-w-0 grow basis-72 wrap-anywhere">
								{question.question}
								{!question.asked && (
									<span className="block text-xs font-normal text-muted-foreground">
										No review asks this any more.
									</span>
								)}
							</span>
							<WorkByAnswer work={question.work} />
						</span>
					</AccordionTrigger>
					<AccordionContent>{renderAnswers(question)}</AccordionContent>
				</AccordionItem>
			))}
		</Accordion>
	);
}

/** How many pieces of work have each answer. The commas are for a screen reader, which reads one name. */
function WorkByAnswer({ work }: Pick<ReviewQuestion, "work">) {
	const counts: [StatusDef, number][] = [
		[MET, work.met],
		[PARTLY_MET, work.partlyMet],
		[NOT_MET, work.notMet],
		[NO_ANSWER_DEFS.NOT_APPLICABLE, work.notApplicable],
		[NO_ANSWER_DEFS.INCONCLUSIVE, work.inconclusive],
	];
	return (
		<span className="flex flex-wrap gap-x-3 gap-y-1 text-xs font-normal text-muted-foreground">
			{counts
				.filter(([, count]) => count > 0)
				.map(([def, count]) => (
					<span key={def.label} className="inline-flex items-center gap-1">
						<span className="sr-only">, </span>
						<def.icon
							aria-hidden
							className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))}
						/>
						<span className="font-medium text-foreground tabular-nums">{formatNumber(count)}</span>{" "}
						{def.label.toLowerCase()}
					</span>
				))}
		</span>
	);
}
