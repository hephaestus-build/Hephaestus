import { lazy, Suspense } from "react";
import type { ReviewCalls as Calls } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { PanelState } from "@/lib/panel-state";

import { callsContentMessage } from "./review-calls";
import type { ReviewCallListProps } from "./ReviewCallList";

export const LazyReviewCallList = lazy(async () => {
	const { ReviewCallList } = await import("./ReviewCallList");
	return { default: ReviewCallList };
});

export const CALLS_DESCRIPTION = "What the review recorded about its calls.";

export interface ReviewCallsProps extends Omit<ReviewCallListProps, "calls"> {
	state: PanelState<{ journal: Calls }>;
	/** A link from a practice can open the section. */
	fold?: { open: boolean; onOpenChange: (open: boolean) => void };
}

/** A review’s journal section appears when the read gives it calls or an access state to show. */
export function ReviewCalls({ state, fold, ...options }: ReviewCallsProps) {
	if (
		state.status === "loading" ||
		(state.status === "ready" &&
			state.journal.contentState === "SHOWN" &&
			state.journal.calls.length === 0)
	) {
		return null;
	}
	const accessMessage =
		state.status === "ready" ? callsContentMessage(state.journal.contentState) : undefined;
	return (
		<Suspense fallback={null}>
			<Section
				level={3}
				size="lg"
				title="Review calls"
				description={CALLS_DESCRIPTION}
				fold={state.status === "error" ? undefined : fold}
				className="min-w-0"
			>
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the review calls"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" &&
					(accessMessage === undefined ? (
						<LazyReviewCallList calls={state.journal.calls} {...options} />
					) : (
						<p className="text-muted-foreground">{accessMessage}</p>
					))}
			</Section>
		</Suspense>
	);
}
