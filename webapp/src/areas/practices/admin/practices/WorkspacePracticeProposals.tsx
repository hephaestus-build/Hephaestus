import { useState } from "react";
import { PracticeChange } from "./PracticeChange";

import type {
	PracticeDefinitionOptions,
	PracticeProposal,
	PracticeVersion,
	Trial,
} from "@/api/types.gen";
import {
	FIELD_ORDER,
	definitionDifferences,
} from "@/areas/practices/admin/practices/practice-definition-fields";
import { PracticeDefinitionFieldValue } from "@/areas/practices/admin/practices/PracticeDefinitionFieldValue";
import { PRACTICE_TRIAL_STATE_DEFS } from "@/areas/practices/vocabulary/practice-trial-state-defs";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { outcomeLabel } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import {
	Collapsible,
	CollapsibleContent,
	CollapsibleSummary,
	CollapsibleTrigger,
} from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";
import { WorkspacePracticeWorkflow, type WorkflowSetup } from "./WorkspacePracticeWorkflow";

type TrialState = PanelState<{
	trial: Pick<Trial, "outcome" | "outcomeRemoved" | "withheldReason">;
}>;

export interface WorkspacePracticeProposalsProps {
	state: PanelState<{ proposals: PracticeProposal[] }>;
	definitionOptions?: PracticeDefinitionOptions;
	selected?: PracticeProposal;
	versions: Readonly<Record<string, Pick<PracticeVersion, "definition" | "number"> | undefined>>;
	/** Your own trial that gave an answer. Without one, another admin ran the trial. */
	result?: TrialState;
	workflow: PanelState<WorkflowSetup>;
	/** A proposal is being dismissed. */
	dismissing: boolean;
	/** A draft is being deleted. */
	deleting: boolean;
	onSelect: (proposal: PracticeProposal | undefined) => void;

	/** Takes a proposal for a practice in use out of the list. */
	onDismiss: (proposal: PracticeProposal) => void;
	/** Deletes a draft for good, with its trials. The admin confirmed it. */
	onDelete: (proposal: PracticeProposal) => void;
	/** The id of the element that takes focus once a deletion takes the draft and its button. */
	deletedFocusId: string;
}

function publication(draft: boolean, older: boolean) {
	if (draft) {
		return {
			label: "New practice",
			warning: "Reviews can use this practice. Feedback starts off.",
		};
	}
	if (older) {
		return {
			label: "Earlier version",
			warning: "This replaces the whole definition, including any newer edits.",
		};
	}
	return {
		label: "Saved change",
		warning: "This replaces the whole definition for future reviews.",
	};
}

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

/** Compare a saved practice with the active version. A trial result belongs to the admin who ran it. */
export function WorkspacePracticeProposals({
	definitionOptions,
	state,
	selected,
	versions,
	result,
	workflow,
	dismissing,
	deleting,
	onSelect,

	onDismiss,
	onDelete,
	deletedFocusId,
}: WorkspacePracticeProposalsProps) {
	const [confirming, setConfirming] = useState<PracticeProposal | null>(null);
	const pending = workflow.status === "ready" && workflow.pending;
	const keepFocusOnPage = useFocusOnLeave(deletedFocusId);
	if (state.status === "loading") {
		return <Skeleton className="h-16 w-full" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load practice drafts" {...state} />;
	}
	if (state.proposals.length === 0) {
		return <p className="text-sm text-muted-foreground">No drafts to review.</p>;
	}

	// The server lists each practice's versions newest first. A saved definition can be reused.
	const latest = new Set<string>();
	const recent: PracticeProposal[] = [];
	const earlier: PracticeProposal[] = [];
	for (const proposal of state.proposals) {
		const live = versions[proposal.expectedVersionId];
		if (latest.has(proposal.slug) || (live && live.number > proposal.versionNumber)) {
			earlier.push(proposal);
		} else {
			recent.push(proposal);
		}
		latest.add(proposal.slug);
	}
	const row = (proposal: PracticeProposal, older: boolean) => {
		const current = versions[proposal.expectedVersionId]?.definition;
		const itemType = definitionOptions?.itemTypes.find((option) => option.kind === proposal.kind);
		const open = proposal.versionId === selected?.versionId;
		const draft = proposal.state === "DRAFT";
		const { label, warning } = publication(draft, older);
		const trialState = definitionFor(PRACTICE_TRIAL_STATE_DEFS, proposal.trialState);
		const number = formatNumber(proposal.versionNumber);
		const fields =
			open && current
				? definitionDifferences(current, proposal.definition)
				: FIELD_ORDER.filter((field) => field !== "SCRIPT" || proposal.definition.script !== null);
		return (
			<Collapsible
				key={proposal.versionId}
				open={open}
				onOpenChange={(next) => onSelect(next ? proposal : undefined)}
			>
				<Item variant="outline">
					<ItemContent>
						<ItemTitle>{proposal.definition.name}</ItemTitle>
						<ItemDescription>
							{proposal.slug} · {label}
						</ItemDescription>
					</ItemContent>
					<ItemActions className="w-full flex-wrap justify-between sm:w-auto">
						<StatusBadge def={trialState} />
						<CollapsibleTrigger
							render={
								<Button variant="outline" size="sm" disabled={pending || dismissing || deleting} />
							}
						>
							{open ? "Hide" : "Review"} version {number}
							<span className="sr-only"> of {proposal.slug}</span>
						</CollapsibleTrigger>
					</ItemActions>
					<CollapsibleContent className="w-full min-w-0">
						{open && (
							<div className="space-y-4 text-sm wrap-anywhere">
								{proposal.trialState === "ANSWERED" && <TrialResult result={result} />}
								<div className="divide-y">
									{fields.map((field) => {
										const saved = (
											<PracticeDefinitionFieldValue
												itemType={itemType}
												field={field}
												definition={proposal.definition}
											/>
										);
										const { label: fieldLabel } = PRACTICE_DEFINITION_FIELDS[field];
										return current ? (
											<PracticeChange
												key={field}
												label={fieldLabel}
												versions={[
													{
														label: "Current",
														value: (
															<PracticeDefinitionFieldValue
																itemType={itemType}
																field={field}
																definition={current}
															/>
														),
													},
													{ label: "Saved", value: saved },
												]}
											/>
										) : (
											<div key={field} className="space-y-1 py-3">
												<h3 className="font-medium">{fieldLabel}</h3>
												{saved}
											</div>
										);
									})}
								</div>
								<Collapsible>
									<CollapsibleSummary>Complete definition</CollapsibleSummary>
									<CollapsibleContent>
										<DefinitionSource definition={proposal.definition} />
									</CollapsibleContent>
								</Collapsible>
								{proposal.trialState !== "ANSWERED" && (
									<p className="font-medium">{trialState.description}</p>
								)}
								<p>
									{draft || current
										? warning
										: "Reload Practice setup to compare this version with the current one."}
								</p>
								{(draft || current) && (
									<WorkspacePracticeWorkflow
										reviewOnly
										key={proposal.versionId}
										state={
											workflow.status === "ready"
												? { ...workflow, pending: pending || dismissing || deleting }
												: workflow
										}
									/>
								)}
								<div className="flex flex-wrap gap-2">
									{draft ? (
										<Button
											ref={keepFocusOnPage}
											variant="destructive"
											data-agent-hidden=""
											pending={deleting}
											disabled={pending}
											onClick={() => setConfirming(proposal)}
										>
											{deleting ? "Deleting…" : "Delete draft"}
										</Button>
									) : (
										<Button
											variant="outline"
											pending={dismissing}
											disabled={pending}
											data-agent-confirm={`Take version ${number} of ${proposal.slug} out of the list for every admin`}
											onClick={() => onDismiss(proposal)}
										>
											{dismissing ? "Dismissing…" : "Dismiss"}
										</Button>
									)}
								</div>
							</div>
						)}
					</CollapsibleContent>
				</Item>
			</Collapsible>
		);
	};
	return (
		<section aria-label="Practice drafts" className="space-y-2">
			{recent.map((proposal) => row(proposal, false))}
			{earlier.length > 0 && (
				<Collapsible>
					<CollapsibleSummary>Earlier versions</CollapsibleSummary>
					<CollapsibleContent>
						<div className="space-y-2">{earlier.map((proposal) => row(proposal, true))}</div>
					</CollapsibleContent>
				</Collapsible>
			)}
			<ConfirmDialog
				subject={confirming}
				title={(draft) => `Delete the draft “${draft.definition.name}”?`}
				description="This deletes the draft with all its versions and trials, for every admin. You cannot undo this."
				confirmLabel="Delete draft"
				onConfirm={onDelete}
				onClose={() => setConfirming(null)}
				agentHidden
			/>
		</section>
	);
}

function DefinitionSource({ definition }: { definition: PracticeProposal["definition"] }) {
	const source = JSON.stringify(definition, null, 2);
	return (
		<CodeBlock size="sm">
			<CodeBlockHeader>
				<CodeBlockTitle>JSON</CodeBlockTitle>
				<CodeBlockActions>
					<CopyButton value={source} aria-label="Copy definition" />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent className="max-h-64" wrap lineNumbers>
				{source}
			</CodeBlockContent>
		</CodeBlock>
	);
}
