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
import { Alert, AlertDescription, AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel, FieldDescription } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import type { PanelState } from "@/lib/panel-state";

export interface WorkspaceWorkflowTestProps {
	result?: PanelState<{
		trial: Pick<
			Trial,
			| "itemId"
			| "itemVersion"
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
	work?: { itemId: string; label: string };
	onStart: (item: string | { itemId: string }) => void;
}

export function WorkspaceWorkflowTest({
	result,
	refusal,
	pending,
	disabled,
	work,
	onStart,
}: WorkspaceWorkflowTestProps) {
	const [url, setUrl] = useState("");
	const trial = result?.status === "ready" ? result.trial : undefined;
	const active = trial !== undefined && isActiveReview(trial.status);
	const busy = disabled === true || pending || active || result?.status === "loading";
	return (
		<section className="space-y-3" data-agent-hidden="">
			{!result && (
				<>
					{work ? (
						<div>
							<p className="text-sm">{work.label}</p>
							<p className="text-sm text-muted-foreground">
								A test uses the workspace’s AI budget and sends no feedback.
							</p>
						</div>
					) : (
						<Field>
							<FieldLabel>Work URL</FieldLabel>
							<FieldDescription>
								Use a pull request, merge request or issue. A test uses the workspace’s AI budget
								and sends no feedback.
							</FieldDescription>
							<Input
								type="url"
								maxLength={2048}
								value={url}
								disabled={busy}
								onChange={(event) => setUrl(event.target.value)}
							/>
						</Field>
					)}
					<Button
						size="sm"
						pending={pending}
						disabled={disabled === true || (!work && !url.trim())}
						onClick={() => onStart(work ? { itemId: work.itemId } : url.trim())}
					>
						{pending ? "Starting…" : "Start test"}
					</Button>
				</>
			)}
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
							{work?.itemId === trial.itemId ? work.label : `Work ${trial.itemId}`}{" "}
							{trial.itemVersion}
						</p>
						<p>
							Version {trial.practiceVersionNumber} · Your test{" "}
							<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, trial.status)} />
						</p>
						{trial.stopReason !== undefined && <p>{reviewStopReasonSentence(trial.stopReason)}</p>}
						{!active && <TestOutcome trial={trial} />}
					</div>
				)}
			</AlertRegion>
			{result?.status === "error" && <QueryErrorAlert title="Couldn’t load the test" {...result} />}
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
		return <p>{reason ?? "You can’t see the result for this work."}</p>;
	}
	const { outcome } = trial;
	if (!outcome) {
		return <p>No result is available.</p>;
	}
	return <PracticeTestResult outcome={outcome} />;
}
