import type { ReactNode } from "react";

import type { ReviewStep } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { PanelState } from "@/lib/panel-state";

import { ReviewStepList } from "./ReviewStepList";

export const STEPS_DESCRIPTION =
	"What the review program says that it did. It does not prove that a source was read.";

export interface ReviewStepsProps {
	state: PanelState<{ steps: ReviewStep[] }>;
	/** Where the browser keeps whether the section is folded. Without it, the section does not fold. */
	foldKey?: string;
	renderDetail?: (step: ReviewStep) => ReactNode;
}

/**
 * The section of a review's page. Most reviews store no steps. So it waits for an answer that has some,
 * instead of drawing a loading section that then goes away.
 */
export function ReviewSteps({ state, foldKey, renderDetail }: ReviewStepsProps) {
	if (state.status === "loading" || (state.status === "ready" && state.steps.length === 0)) {
		return null;
	}
	return (
		<Section
			level={3}
			size="lg"
			title="Steps"
			description={STEPS_DESCRIPTION}
			foldKey={state.status === "error" ? undefined : foldKey}
			className="min-w-0"
		>
			{state.status === "error" ? (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the steps"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			) : (
				<ReviewStepList steps={state.steps} renderDetail={renderDetail} />
			)}
		</Section>
	);
}
