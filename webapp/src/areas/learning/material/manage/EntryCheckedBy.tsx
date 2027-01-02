import type { ReactElement } from "react";

import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { andList, capitalise } from "@/lib/text";

import type { EntryCriterion, LearningEntryUse, ManagedEntry } from "./learning-api";
import { learningKindName } from "./learning-words";

export interface EntryCheckedByProps {
	entry: ManagedEntry;
	/**
	 * The questions of the Workflow versions in use that name the entry. An earlier version can name
	 * it too: `entry.namedBy` says so, and this list does not.
	 */
	state: PanelState<{ criteria: readonly EntryCriterion[] }>;
	/** A link without content to the page of a Workflow. */
	workflowLink: (workflow: EntryCriterion["workflow"]) => ReactElement;
}

const USE_WORDS = {
	CRITERION: "a question",
	CHECK: "a Check",
	FINDING: "a Finding",
} satisfies Record<LearningEntryUse, string>;

/**
 * The questions that a Review asks and that name a competency or a practice, each with its Workflow.
 * It also says why an entry that something names cannot be deleted.
 */
export function EntryCheckedBy({ entry, state, workflowLink }: EntryCheckedByProps) {
	const kind = learningKindName(entry.kind).toLowerCase();
	return (
		<Section
			level={2}
			title="Checked by"
			description={`The questions that a Review asks about the work and that name this ${kind}.`}
		>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading the questions">
					<Skeleton className="h-14 w-full" />
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the questions"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<Questions
					kind={kind}
					criteria={state.criteria}
					namedByEarlierVersion={entry.namedBy.includes("CRITERION")}
					workflowLink={workflowLink}
				/>
			)}
			{entry.namedBy.length > 0 && (
				<p className="text-sm text-pretty text-muted-foreground">
					{capitalise(andList.format(entry.namedBy.map((use) => USE_WORDS[use])))}{" "}
					{entry.namedBy.length === 1 ? "names" : "name"} this {kind}, so it cannot be deleted.
					{entry.state === "ACTIVE" && " To hide it from members, archive it."}
				</p>
			)}
		</Section>
	);
}

const sameQuestion = (a: EntryCriterion) => (b: EntryCriterion) => a.criterionId === b.criterionId;

function Questions({
	kind,
	criteria,
	namedByEarlierVersion,
	workflowLink,
}: Pick<EntryCheckedByProps, "workflowLink"> & {
	kind: string;
	criteria: readonly EntryCriterion[];
	namedByEarlierVersion: boolean;
}) {
	if (criteria.length === 0) {
		return (
			<p className="text-sm text-pretty text-muted-foreground">
				{namedByEarlierVersion
					? `No question of a Workflow version in use names this ${kind}. A question of an earlier version does.`
					: `No question names this ${kind}.`}
			</p>
		);
	}
	const questions = criteria.filter(
		(criterion, index) => criteria.findIndex(sameQuestion(criterion)) === index,
	);
	return (
		<>
			<ItemGroup role="list" variant="outline">
				{questions.map((criterion) => (
					<Item key={criterion.criterionId} role="listitem" variant="row">
						<ItemContent>
							<ItemTitle>{criterion.question}</ItemTitle>
							<ItemDescription>
								<InlineLink render={workflowLink(criterion.workflow)}>
									{criterion.workflow.name}
								</InlineLink>
								{" · "}
								{basisWords(criteria.filter(sameQuestion(criterion)), kind)}
							</ItemDescription>
						</ItemContent>
					</Item>
				))}
			</ItemGroup>
			<div className="text-sm text-pretty text-muted-foreground">
				<p>Based on: this {kind} is the reason for the question.</p>
				<p>Relevant to: this {kind} helps to understand the answer.</p>
			</div>
		</>
	);
}

function basisWords(criteria: readonly EntryCriterion[], kind: string): string {
	const bases = new Set(criteria.map(({ basis }) => basis));
	if (bases.size === 2) {
		return `Based on this ${kind} and relevant to it`;
	}
	return bases.has("BASED_ON") ? `Based on this ${kind}` : `Relevant to this ${kind}`;
}
