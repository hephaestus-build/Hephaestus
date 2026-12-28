import type { ReviewStep } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { PanelState } from "@/lib/panel-state";

import { ReviewStepList } from "./ReviewStepList";

export const STEPS_DESCRIPTION =
	"The review program reports these steps. The log doesn’t prove that it read a source.";

export interface ReviewStepsProps {
	state: PanelState<{ steps: ReviewStep[] }>;
	/** Where the browser keeps whether the section is folded. Without it, the section does not fold. */
	foldKey?: string;
	onInspect?: (step: ReviewStep) => void;
}

/**
 * The section of a review's page. Most reviews store no steps. So it waits for an answer that has some,
 * instead of drawing a loading section that then goes away.
 */
export function ReviewSteps({ state, foldKey, onInspect }: ReviewStepsProps) {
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
					title="Couldn’t load the steps"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			) : (
				<ReviewStepList steps={state.steps} onInspect={onInspect} />
			)}
		</Section>
	);
}
