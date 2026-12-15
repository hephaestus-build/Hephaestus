import type { PracticeDefinition, PracticeProposal, Trial } from "@/api/types.gen";
import {
	FIELD_ORDER,
	PRACTICE_DEFINITION_FIELDS,
	definitionDifferences,
} from "@/components/admin/practices/practice-definition-fields";
import { PracticeDefinitionFieldValue } from "@/components/admin/practices/PracticeDefinitionFieldValue";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { outcomeLabel } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";

type TrialState = PanelState<{ trial: Pick<Trial, "outcome" | "outcomeRemoved"> }>;

export interface WorkspacePracticeProposalsProps {
	state: PanelState<{ proposals: PracticeProposal[] }>;
	selected?: PracticeProposal;
	current?: PracticeDefinition;
	result?: TrialState;
	pending: boolean;
	onSelect: (proposal: PracticeProposal | undefined) => void;
	onPublish: (proposal: PracticeProposal) => void;
}

function TrialResult({ proposal, result }: { proposal: PracticeProposal; result?: TrialState }) {
	if (!proposal.tried) {
		return <p>No finished trial for this version.</p>;
	}
	if (!result) {
		return <p>Trial complete. Only the admin who ran it can see the outcome.</p>;
	}
	if (result.status === "loading") {
		return <Skeleton className="h-5 w-48" />;
	}
	if (result.status === "error") {
		return <QueryErrorAlert title="We could not load the trial outcome" {...result} />;
	}
	const { outcome, outcomeRemoved } = result.trial;
	if (outcomeRemoved || !outcome) {
		return <p>Trial complete. The outcome is no longer available.</p>;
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
	current,
	result,
	pending,
	onSelect,
	onPublish,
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

	return (
		<section aria-label="Practice drafts" className="space-y-2">
			{state.proposals.map((proposal) => {
				const open = proposal.versionId === selected?.versionId;
				const draft = proposal.state === "DRAFT";
				const action = draft ? "Put in use" : "Make current";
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
									{proposal.slug} · {draft ? "New practice" : "Proposed change"}
								</ItemDescription>
							</ItemContent>
							<ItemActions>
								<CollapsibleTrigger
									render={<Button variant="outline" size="sm" disabled={pending} />}
								>
									{open ? "Hide" : "Review"} version {number}
									<span className="sr-only"> of {proposal.slug}</span>
								</CollapsibleTrigger>
							</ItemActions>
							<CollapsibleContent className="w-full min-w-0">
								{open && (
									<div className="space-y-4 text-sm wrap-anywhere">
										<TrialResult proposal={proposal} result={result} />
										{current && <p>Compare the current and proposed values for each change.</p>}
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
															{current && <p>Proposed</p>}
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
											{draft
												? "Reviews can use this practice. Feedback starts off."
												: "This replaces the whole definition for future reviews."}
										</p>
										<Button
											pending={pending}
											data-agent-confirm={`Put version ${number} of ${proposal.slug} in use`}
											onClick={() => onPublish(proposal)}
										>
											{pending ? "Saving…" : action}
										</Button>
									</div>
								)}
							</CollapsibleContent>
						</Item>
					</Collapsible>
				);
			})}
		</section>
	);
}
