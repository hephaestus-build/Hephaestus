import { fn } from "storybook/test";
import { callJournal } from "@/areas/evaluation/traces/review-call-fixtures";
import { ReviewCalls } from "@/areas/evaluation/traces/ReviewCalls";

export const retryCalls = fn();
export function reviewCallsExample(id: string, status: "loading" | "error" | "empty" | "ready") {
	if (status === "loading") {
		return <ReviewCalls state={{ status }} />;
	}
	if (status === "error") {
		return (
			<ReviewCalls
				state={{ status, pending: false, error: { status: 500 }, onRetry: retryCalls }}
			/>
		);
	}
	return (
		<ReviewCalls
			state={{
				status: "ready",
				journal: status === "empty" ? callJournal(id, []) : callJournal(id),
			}}
		/>
	);
}
