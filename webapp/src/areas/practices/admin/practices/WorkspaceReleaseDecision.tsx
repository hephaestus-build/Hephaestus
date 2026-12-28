import { useEffect, useEffectEvent, useState } from "react";
import type {
	PracticeReleaseProposal,
	PreviewPracticeReleaseRequest,
	AcceptPracticeReleaseRequest,
	VersionWorkflow,
} from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	Alert,
	AlertAction,
	AlertDescription,
	AlertRegion,
	AlertTitle,
} from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldLabel, FieldContent, FieldDescription } from "@/components/ui/field";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";
import { problemDetailOf } from "@/lib/problem-detail";
import { PracticeReleasePackageWarning, ReleaseWorkflowChoice } from "./PracticeReleaseReview";
import { testStatus } from "./workflow-status";
import { WorkspaceExpectation, reasonProblem, type Answer } from "./WorkspaceExpectation";

export interface WorkspaceReleaseActions {
	revision?: number;
	preview?: { key: string; state: PanelState<{ proposal: PracticeReleaseProposal }> };
	onPreview: (key: string, slug: string, body: PreviewPracticeReleaseRequest) => void;
	/** `offer` is the listed update; `preview` holds the tag of the exact result to save. */
	onAccept: (
		offer: PracticeReleaseProposal,
		preview: PracticeReleaseProposal,
		body: AcceptPracticeReleaseRequest,
	) => void;
}

export function workflowLabel(workflow: VersionWorkflow) {
	const pkg = workflow.workflowPackage;
	if (pkg) {
		return [
			pkg.name,
			pkg.version === undefined ? undefined : `Version ${formatNumber(pkg.version)}`,
			pkg.practiceKey,
		]
			.filter(Boolean)
			.join(" · ");
	}
	return {
		STANDARD: "Standard",
		MANUAL: "Manual review",
		GUIDE: "Guide only",
		PACKAGE: "Workflow package",
	}[workflow.kind];
}

export function WorkspaceReleaseDecision({
	offer,
	choices,
	ready,
	disabled = false,
	pending,
	decision,
	onDecline,
}: {
	offer: PracticeReleaseProposal;
	choices: PreviewPracticeReleaseRequest["choices"];
	ready: boolean;
	/** Another decision is being saved. */
	disabled?: boolean;
	/** The decision on this update that is being saved. */
	pending: "accept" | "decline" | null;
	decision: WorkspaceReleaseActions;
	onDecline: () => void;
}) {
	const locked = disabled || pending !== null;
	const [workflowChoice, choose] = useState(offer.workflowChoice);
	const [selected, select] = useState([offer.practiceSlug]);
	const [basis, setBasis] = useState(offer.etag);
	if (basis !== offer.etag) {
		setBasis(offer.etag);
		choose(offer.workflowChoice);
		select([offer.practiceSlug]);
	}
	const [answers, answer] = useState(new Map<string, Answer>());
	const [confirmation, confirm] = useState<string>();
	const targets = offer.targets
		.filter((t) => selected.includes(t.practiceSlug))
		.map(({ practiceSlug, expectedVersionId }) => ({ practiceSlug, expectedVersionId }));
	const body = { choices, workflowChoice, targets, reset: false };
	const key = JSON.stringify([offer.practiceSlug, offer.etag, body, decision.revision]);
	const read = useEffectEvent((requestKey: string) =>
		decision.onPreview(requestKey, offer.practiceSlug, body),
	);
	useEffect(() => {
		if (ready) {
			read(key);
		}
	}, [ready, key]);
	const state = ready && decision.preview?.key === key ? decision.preview.state : undefined;
	const preview = state?.status === "ready" ? state.proposal : undefined;
	const changes = workflowChoice === "OFFERED" ? (preview ?? offer).packageChanges : null;
	const rows = preview?.targets ?? offer.targets;
	const changed =
		preview?.displacedEdits.map((field) => PRACTICE_DEFINITION_FIELDS[field].label) ?? [];
	const chosen = rows.filter((row) => selected.includes(row.practiceSlug));
	const confirmed = preview !== undefined && preview.etag === confirmation;
	const canAccept =
		preview !== undefined &&
		(!preview.mixed || confirmed) &&
		chosen.length === selected.length &&
		chosen.length > 0 &&
		chosen.every((target) => {
			const response = answers.get(target.practiceSlug);
			return (
				target.selected === true &&
				target.blockedReason === undefined &&
				(target.needsExpectation !== true ||
					(response?.expectation !== undefined && reasonProblem(response.reason) === null))
			);
		});
	const setAnswer = (slug: string, change: Answer) => answer(new Map(answers).set(slug, change));
	const submit = () => {
		if (!preview || !canAccept) {
			return;
		}
		decision.onAccept(offer, preview, {
			choices,
			workflowChoice,
			confirmNotTested: preview.mixed && confirmed,
			targets: chosen.map(({ practiceSlug, expectedVersionId, needsExpectation }) => {
				const response = answers.get(practiceSlug);
				return {
					practiceSlug,
					expectedVersionId,
					...(needsExpectation === true && response
						? { expectation: response.expectation, reason: response.reason.trim() }
						: {}),
				};
			}),
		});
	};
	const [seen, remember] = useState(key);
	if (seen !== key) {
		remember(key);
		confirm(undefined);
		answer(new Map([...answers].map(([slug, { reason }]) => [slug, { reason }])));
	}
	return (
		<div className="space-y-4 text-sm">
			<Section level={3} size="sm" title="Workflow">
				{offer.baseWorkflow && <p>Adopted workflow: {workflowLabel(offer.baseWorkflow)}</p>}
				{offer.currentWorkflow.workflowPackage && !offer.offeredWorkflow.workflowPackage && (
					<p>The catalog no longer includes this workflow package.</p>
				)}
				<ReleaseWorkflowChoice
					current={workflowLabel(offer.currentWorkflow)}
					offered={workflowLabel(offer.offeredWorkflow)}
					value={workflowChoice}
					disabled={locked}
					onChange={(value) => {
						choose(value);
						select([offer.practiceSlug]);
					}}
				/>
				{changes && <PracticeReleasePackageWarning changes={changes} />}
			</Section>
			<PreviewStatus checking={ready} state={state} />
			{preview && (
				<p>
					{preview.guideChanged ? "The guide changes." : "The guide stays the same."}{" "}
					{preview.checkChanged ? "The check changes." : "The check stays the same."}
				</p>
			)}
			{changed.length > 0 && <p>Your local edits will be replaced in {changed.join(", ")}.</p>}
			{rows.map((row) => (
				<ReleaseTarget
					key={row.practiceSlug}
					target={row}
					checked={selected.includes(row.practiceSlug)}
					fixed={row.practiceSlug === offer.practiceSlug}
					locked={locked}
					previewed={preview !== undefined}
					answer={answers.get(row.practiceSlug) ?? { reason: "" }}
					onAnswer={(value) => setAnswer(row.practiceSlug, value)}
					onCheckedChange={(value) =>
						select(
							value
								? [...selected, row.practiceSlug]
								: selected.filter((slug) => slug !== row.practiceSlug),
						)
					}
				/>
			))}
			{preview?.mixed === true && (
				<Field orientation="horizontal">
					<Checkbox
						disabled={locked}
						checked={confirmed}
						onCheckedChange={(value) => confirm(value ? preview.etag : undefined)}
					/>
					<FieldLabel>Use this combination without a test</FieldLabel>
				</Field>
			)}
			<div className="flex flex-wrap gap-2">
				<Button
					data-agent-confirm="Use these catalog changes for future reviews."
					disabled={locked || !canAccept}
					pending={pending === "accept"}
					onClick={submit}
				>
					{pending === "accept" ? "Accepting selected fields…" : "Accept selected fields"}
				</Button>
				{offer.pending && (
					<Button
						variant="outline"
						data-agent-confirm="Decline this catalog update for the workspace."
						pending={pending === "decline"}
						disabled={locked}
						onClick={onDecline}
					>
						{pending === "decline" ? "Declining update…" : "Decline this update"}
					</Button>
				)}
			</div>
			{offer.pending && (
				<p>Declining keeps your practice as it is. You can review this update again.</p>
			)}
		</div>
	);
}

/** Says that the choice is being checked, or why it could not be. */
function PreviewStatus({
	checking,
	state,
}: {
	checking: boolean;
	state: PanelState<unknown> | undefined;
}) {
	return (
		<AlertRegion>
			{checking && (!state || state.status === "loading") && "Checking the selected changes…"}
			{state?.status === "error" && (
				// QueryErrorAlert offers no Retry for a conflict. Here Retry reads the changed update.
				<Alert variant="destructive">
					<AlertTitle>We could not check the selected changes</AlertTitle>
					<AlertDescription>{problemDetailOf(state.error)}</AlertDescription>
					<AlertAction>
						<Button size="sm" variant="outline" pending={state.pending} onClick={state.onRetry}>
							Retry
						</Button>
					</AlertAction>
				</Alert>
			)}
		</AlertRegion>
	);
}

/** One practice that the update can change, with the question it asks before it is accepted. */
function ReleaseTarget({
	target,
	checked,
	fixed,
	locked,
	previewed,
	answer,
	onAnswer,
	onCheckedChange,
}: {
	target: PracticeReleaseProposal["targets"][number];
	checked: boolean;
	/** The practice that the update is for: it cannot leave the selection. */
	fixed: boolean;
	locked: boolean;
	previewed: boolean;
	answer: Answer;
	onAnswer: (answer: Answer) => void;
	onCheckedChange: (checked: boolean) => void;
}) {
	return (
		<div className="space-y-2">
			<Field orientation="horizontal">
				<Checkbox
					disabled={fixed || locked || (target.blockedReason !== undefined && !checked)}
					checked={checked}
					onCheckedChange={onCheckedChange}
				/>
				<FieldContent>
					<FieldLabel>{target.name}</FieldLabel>
					{previewed && (
						<FieldDescription>
							{workflowLabel(target.before)} → {workflowLabel(target.after)}
						</FieldDescription>
					)}
					{target.blockedReason !== undefined && (
						<FieldDescription>{target.blockedReason}</FieldDescription>
					)}
				</FieldContent>
			</Field>
			{previewed && checked && target.testState !== "NOT_NEEDED" && (
				<StatusBadge def={testStatus[target.testState]} />
			)}
			{previewed && checked && target.needsExpectation === true && (
				<WorkspaceExpectation
					name={target.name}
					answer={answer}
					disabled={locked}
					onChange={onAnswer}
				/>
			)}
		</div>
	);
}
