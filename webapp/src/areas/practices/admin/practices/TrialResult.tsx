import type { Trial } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { outcomeLabel } from "@/components/practice-vocabulary/outcome-defs";
import {
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

type TrialState = PanelState<{
	trial: Pick<Trial, "status" | "stopReason" | "outcome" | "outcomeRemoved" | "withheldReason">;
}>;

export function TrialResult({
	result,
	title = "Your latest trial",
}: {
	result?: TrialState;
	title?: string;
}) {
	if (!result) {
		return <p>No test selected.</p>;
	}
	if (result.status === "loading") {
		return <Skeleton className="h-5 w-48" />;
	}
	if (result.status === "error") {
		return <QueryErrorAlert title="Couldn’t load the trial outcome" {...result} />;
	}
	const { outcome, outcomeRemoved, withheldReason, status, stopReason } = result.trial;
	if (status !== "COMPLETE" && !outcome) {
		return (
			<div className="space-y-2">
				<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, status)} />
				{stopReason !== undefined && <p>{reviewStopReasonSentence(stopReason)}</p>}
			</div>
		);
	}
	if (outcomeRemoved) {
		return <p>Trial complete. The outcome is no longer available.</p>;
	}
	// A trial has this reason only when a team outcome stays out. It comes back when the rule is met again.
	if (withheldReason === "RESULT_WITHHELD") {
		return (
			<p>
				Trial complete. You can see the outcome for a team’s work only while you belong to that team
				and the team mentor is on.
			</p>
		);
	}
	if (!outcome) {
		return <p>Trial complete. No outcome is available.</p>;
	}
	return (
		<div data-agent-hidden="">
			<p className="font-medium">
				{title} · {outcomeLabel(outcome.outcome, outcome.problems.length)}
			</p>
			<p className="whitespace-pre-wrap">{outcome.summary}</p>
			<NotReadNote notRead={outcome.notRead ?? null} />
		</div>
	);
}
