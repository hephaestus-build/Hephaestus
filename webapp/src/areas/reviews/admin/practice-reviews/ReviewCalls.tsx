import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { PanelState } from "@/lib/panel-state";
import { ReviewCallList, type ReviewCallListProps } from "./ReviewCallList";

export interface ReviewCallsProps extends Omit<ReviewCallListProps, "calls"> {
	state: PanelState<Pick<ReviewCallListProps, "calls">>;
}

export function ReviewCalls({ state, ...options }: ReviewCallsProps) {
	return (
		<Section level={3} size="lg" title="Review calls" className="min-w-0">
			{state.status === "loading" && <p role="status">Loading review calls…</p>}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the review calls"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <ReviewCallList calls={state.calls} {...options} />}
		</Section>
	);
}
