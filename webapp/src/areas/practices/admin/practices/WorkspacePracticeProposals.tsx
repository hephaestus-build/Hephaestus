import type { PracticeProposal, PracticeVersion, Trial } from "@/api/types.gen";
import {
	FIELD_ORDER,
	PRACTICE_DEFINITION_FIELDS,
	definitionDifferences,
} from "@/areas/practices/admin/practices/practice-definition-fields";
import { PracticeDefinitionFieldValue } from "@/areas/practices/admin/practices/PracticeDefinitionFieldValue";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { outcomeLabel } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";

type TrialState = PanelState<{
	trial: Pick<Trial, "outcome" | "outcomeRemoved" | "withheldReason">;
}>;

export interface WorkspacePracticeProposalsProps {
	state: PanelState<{ proposals: PracticeProposal[] }>;
	selected?: PracticeProposal;
	versions: Readonly<Record<string, Pick<PracticeVersion, "definition" | "number"> | undefined>>;
	result?: TrialState;
	/** A proposal is being put in use. */
	pending: boolean;
	/** A proposal is being dismissed. */
	dismissing: boolean;
	onSelect: (proposal: PracticeProposal | undefined) => void;
	onPublish: (proposal: PracticeProposal) => void;
	/** Takes a proposal for a practice in use out of the list. A draft has no such action: an admin deletes it. */
	onDismiss: (proposal: PracticeProposal) => void;
}

function publication(draft: boolean, older: boolean) {
	if (draft) {
		return {
			label: "New practice",
			action: "Put in use",
			warning: "Reviews can use this practice. Feedback starts off.",
		};
	}
	if (older) {
		return {
			label: "Earlier version",
			action: "Restore this definition",
			warning: "This replaces the whole definition, including any newer edits.",
		};
	}
	return {
		label: "Saved change",
		action: "Make current",
		warning: "This replaces the whole definition for future reviews.",
	};
}

function TrialResult({ proposal, result }: { proposal: PracticeProposal; result?: TrialState }) {
	if (!proposal.tried) {
		return <p>No finished trial for this version.</p>;
	}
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
				Your latest trial · {outcomeLabel(outcome.outcome, outcome.problems.length)}
			</p>
			<p className="whitespace-pre-wrap">{outcome.summary}</p>
		</div>
	);
}

export function WorkspacePracticeProposals({
	state,
	selected,
	versions,
	result,
	pending,
	dismissing,
	onSelect,
	onPublish,
	onDismiss,
}: WorkspacePracticeProposalsProps) {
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
		const open = proposal.versionId === selected?.versionId;
		const draft = proposal.state === "DRAFT";
		const { action, label, warning } = publication(draft, older);
		const number = formatNumber(proposal.versionNumber);
		const fields =
			open && current ? definitionDifferences(current, proposal.definition) : FIELD_ORDER;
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
					<ItemActions>
						<CollapsibleTrigger
							render={<Button variant="outline" size="sm" disabled={pending || dismissing} />}
						>
							{open ? "Hide" : "Review"} version {number}
							<span className="sr-only"> of {proposal.slug}</span>
						</CollapsibleTrigger>
					</ItemActions>
					<CollapsibleContent className="w-full min-w-0">
						{open && (
							<div className="space-y-4 text-sm wrap-anywhere">
								<TrialResult proposal={proposal} result={result} />
								{current && <p>Compare the current and saved values for each change.</p>}
								<dl className="space-y-3">
									{fields.map((field) => (
										<div key={field}>
											<dt className="mb-1 font-medium">
												{PRACTICE_DEFINITION_FIELDS[field].label}
											</dt>
											<dd className={current ? "grid gap-3 md:grid-cols-2" : undefined}>
												{current && (
													<div className="min-w-0 text-muted-foreground">
														<p>Current</p>
														<PracticeDefinitionFieldValue field={field} definition={current} />
													</div>
												)}
												<div className="min-w-0">
													{current && <p>Saved</p>}
													<PracticeDefinitionFieldValue
														field={field}
														definition={proposal.definition}
													/>
												</div>
											</dd>
										</div>
									))}
								</dl>
								<details>
									<summary className="cursor-pointer">Complete definition</summary>
									<pre className="max-h-64 overflow-auto text-xs">
										{JSON.stringify(proposal.definition, null, 2)}
									</pre>
								</details>
								<p>
									{draft || current
										? warning
										: "Reload Practice setup to compare this version with the current one."}
								</p>
								<div className="flex flex-wrap gap-2">
									<Button
										pending={pending}
										disabled={dismissing || (!draft && !current)}
										data-agent-confirm={`Put version ${number} of ${proposal.slug} in use`}
										onClick={() => onPublish(proposal)}
									>
										{pending ? "Saving…" : action}
									</Button>
									{!draft && (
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
				<details className="space-y-2">
					<summary className="cursor-pointer">Earlier versions</summary>
					{earlier.map((proposal) => row(proposal, true))}
				</details>
			)}
		</section>
	);
}
