import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";

import { callsContentMessage } from "./review-calls";
import { ReviewCallList } from "./ReviewCallList";
import type { ReviewCallsProps } from "./ReviewCalls";

interface Props {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	state: ReviewCallsProps["state"];
	detail?: ReviewCallsProps["detail"];
}

export function CalibrationCalls({ open, onOpenChange, state, detail }: Props) {
	return (
		<Collapsible open={open} onOpenChange={onOpenChange}>
			<CollapsibleSummary>View review calls</CollapsibleSummary>
			<CollapsibleContent>
				<Calls state={state} detail={detail} />
			</CollapsibleContent>
		</Collapsible>
	);
}

function Calls({ state, detail }: Pick<Props, "state" | "detail">) {
	if (state.status === "error") {
		return <p role="status">These review calls are unavailable.</p>;
	}
	if (state.status === "loading") {
		return <p role="status">Loading review calls…</p>;
	}
	const { calls, contentState } = state.journal;
	const contentMessage = callsContentMessage(contentState);
	if (contentMessage !== undefined) {
		return <p role="status">{contentMessage}</p>;
	}
	if (calls.length === 0) {
		return <p>No calls were recorded for this run.</p>;
	}
	return <ReviewCallList calls={calls} detail={detail} />;
}
