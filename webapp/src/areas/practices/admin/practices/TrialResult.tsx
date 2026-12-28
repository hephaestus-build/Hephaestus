import type { Trial } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { outcomeLabel } from "@/components/practice-vocabulary/outcome-defs";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

type TrialState = PanelState<{
	trial: Pick<Trial, "outcome" | "outcomeRemoved" | "withheldReason">;
}>;

export function TrialResult({
	result,
	title = "Your latest trial",
}: {
	result?: TrialState;
	title?: string;
}) {
	if (!result) {
		return <p>Trial complete. Another admin ran it, so you cannot see the outcome.</p>;
	}
	if (result.status === "loading") {
		return <Skeleton className="h-5 w-48" />;
	}
	if (result.status === "error") {
		return <QueryErrorAlert title="We could not load the trial outcome" {...result} />;
	}
	const { outcome, outcomeRemoved, withheldReason } = result.trial;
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
		return <p>Trial complete. It has no outcome to show.</p>;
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
