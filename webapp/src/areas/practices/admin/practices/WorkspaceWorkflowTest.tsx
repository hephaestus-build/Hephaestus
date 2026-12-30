import { useState } from "react";
import type { Trial } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { PracticeTestResult } from "@/components/practice-vocabulary/PracticeTestResult";
import {
	isActiveReview,
	REVIEW_STATUS_DEFS,
	reviewReasonSentence,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Alert, AlertDescription, AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel, FieldDescription } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import type { PanelState } from "@/lib/panel-state";

export interface WorkspaceWorkflowTestProps {
	itemKind: string;
	result?: PanelState<{
		trial: Pick<
			Trial,
			| "status"
			| "outcome"
			| "outcomeRemoved"
			| "stopReason"
			| "withheldReason"
			| "practiceVersionNumber"
		>;
	}>;
	refusal?: string;
	pending: boolean;
	disabled?: boolean;
	onStart: (itemUrl: string) => void;
}

export function WorkspaceWorkflowTest({
	itemKind,
	result,
	refusal,
	pending,
	disabled,
	onStart,
}: WorkspaceWorkflowTestProps) {
	const [url, setUrl] = useState("");
	const trial = result?.status === "ready" ? result.trial : undefined;
	const active = trial !== undefined && isActiveReview(trial.status);
	const busy = disabled === true || pending || active || result?.status === "loading";
	return (
		<section className="space-y-3" data-agent-hidden="">
			<Field>
				<FieldLabel>Work URL</FieldLabel>
				<FieldDescription>
					<WorkTypeLabel itemKind={itemKind} /> · A test uses the workspace’s AI budget and sends no
					feedback.
				</FieldDescription>
				<Input
					type="url"
					maxLength={2048}
					value={url}
					disabled={busy}
					onChange={(event) => setUrl(event.target.value)}
				/>
			</Field>
			<Button
				size="sm"
				pending={pending}
				disabled={disabled === true || !url.trim() || active || result?.status === "loading"}
				onClick={() => onStart(url.trim())}
			>
				{pending ? "Starting…" : "Start test"}
			</Button>
			<AlertRegion>
				{refusal !== undefined && (
					<Alert variant="destructive">
						<AlertDescription>{refusal}</AlertDescription>
					</Alert>
				)}
				{result?.status === "loading" && "Loading the test…"}
				{trial && (
					<div className="space-y-2">
						<p>
							Your test · Version {trial.practiceVersionNumber}{" "}
							<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, trial.status)} />
						</p>
						{trial.stopReason !== undefined && <p>{reviewStopReasonSentence(trial.stopReason)}</p>}
						{!active && <TestOutcome trial={trial} />}
					</div>
				)}
			</AlertRegion>
			{result?.status === "error" && (
				<QueryErrorAlert title="We could not load the test" {...result} />
			)}
		</section>
	);
}

function TestOutcome({
	trial,
}: {
	trial: Pick<Trial, "outcome" | "outcomeRemoved" | "withheldReason">;
}) {
	if (trial.outcomeRemoved) {
		return <p>The test result is no longer available.</p>;
	}
	if (trial.withheldReason !== undefined) {
		// Only RESULT_WITHHELD hides a result. Any other reason says why the run has none.
		const reason =
			trial.withheldReason === "RESULT_WITHHELD"
				? undefined
				: reviewReasonSentence(trial.withheldReason);
		return <p>{reason ?? "You cannot see the result for this work."}</p>;
	}
	const { outcome } = trial;
	if (!outcome) {
		return <p>No result is available.</p>;
	}
	return <PracticeTestResult outcome={outcome} />;
}
