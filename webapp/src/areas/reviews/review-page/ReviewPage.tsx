import { type ReactElement, type ReactNode, useState } from "react";

import {
	ChevronDownIcon,
	ChevronRightIcon,
	HistoryIcon,
	MessageSquareIcon,
	WorkflowIcon,
} from "lucide-react";
import type { ItemRef, ReviewRef, ReviewResultCounts } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";

import {
	countReviewOutcomes,
	type OutcomeFilter,
	outcomeSlots,
} from "@/components/practice-vocabulary/review-outcome-counts";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import {
	Collapsible,
	CollapsibleContent,
	CollapsibleSummary,
	CollapsibleTrigger,
} from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsList, TabsTrigger, TabsContent } from "@/components/ui/tabs";
import { useIsMobile } from "@/hooks/use-mobile";
import { useNow } from "@/hooks/use-now";
import { formatCalendarDate, formatDayTime } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";
import { groupCaseResults, type CaseResultSummary } from "./review-case-model";

const START_REASONS = {
	EVENT: "Started by activity on the work",
	REQUEST: "Started on request",
	SCHEDULE: "Started on schedule",
	BACKFILL: "Started while importing earlier work",
	TRIAL: "Started as a practice trial",
} satisfies Record<ReviewRef["origin"], string>;

const SECTIONS = [
	{ key: "changes", label: "Changes", icon: HistoryIcon },
	{ key: "feedback", label: "Feedback", icon: MessageSquareIcon },
	{ key: "workflow", label: "Workflow", icon: WorkflowIcon },
] as const;

export type ReviewView = "evidence" | (typeof SECTIONS)[number]["key"];

export type ListedReviewResult = CaseResultSummary & { summary?: string | null };

export interface ReviewPageProps {
	summaries?: Partial<Record<Exclude<ReviewView, "evidence">, ReactNode>>;
	results?: ListedReviewResult[];
	selectedResult?: string;
	onResult?: (id: string | undefined) => void;
	failure?: string;
	state:
		| { status: "locked" }
		| PanelState<{
				item?: ItemRef;
				reviewStatus: ReviewRef["status"];
				createdAt: Date;
				origin?: ReviewRef["origin"];
				source?: string;
				reviewedVersion?: string;
				files?: string;
				startedBy?: string;
				elapsed?: string;
				cost?: string;
				outcomes?: ReviewResultCounts;
				practiceProgress?: string;
		  }>;
	back: ReactNode;
	work?: ReactElement;
	actions?: ReactElement;
	admin?: ReactNode;
	view?: ReviewView;
	defaultView?: ReviewView;
	onViewChange?: (view: ReviewView) => void;
	outcome?: OutcomeFilter;
	renderOutcome?: (outcome: OutcomeFilter) => ReactElement;
	practices?: (outcome: OutcomeFilter | undefined, selected?: string) => ReactNode;
	workflow?: ReactNode;
	timeline?: ReactElement | false;
	workflowTab?: "path" | "step";
	onWorkflowTab?: (tab: "path" | "step") => void;
	feedback?: ReactNode;
	changes?: ReactNode;
}

export function ReviewPage({
	summaries,
	results,
	selectedResult,
	onResult,
	failure,
	state,
	back,
	work,
	actions,
	admin,
	view: controlledView,
	defaultView = "evidence",
	onViewChange,
	outcome,
	renderOutcome,
	practices,
	timeline,
	workflowTab,
	onWorkflowTab,
	workflow,
	feedback,
	changes,
}: ReviewPageProps) {
	const [localView, setLocalView] = useState<ReviewView>(defaultView);
	const view = controlledView ?? localView;
	const setView = onViewChange ?? setLocalView;
	const now = useNow();
	const ready = state.status === "ready" ? state : undefined;
	const item = ready?.item;
	const title = item?.title ?? item?.label ?? "Review";
	return (
		<PageLayout>
			<PageHeader
				title={title}
				back={back}
				actions={actions}
				status={
					ready && <StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, ready.reviewStatus)} />
				}
				description={
					ready && (
						<div className="flex flex-wrap gap-x-3 gap-y-1">
							{item?.title !== undefined && work && (
								<InlineLink render={work}>{itemName(item)}</InlineLink>
							)}
							<time dateTime={ready.createdAt.toISOString()}>
								{item === undefined
									? formatCalendarDate(ready.createdAt)
									: formatDayTime(ready.createdAt, new Date(now))}
							</time>
							{ready.source !== undefined && <span>{ready.source}</span>}

							{ready.files !== undefined && <span>{ready.files}</span>}
							{ready.startedBy ??
								(ready.origin !== undefined &&
									definitionFor(START_REASONS, ready.origin, "Start reason unavailable"))}
							{ready.elapsed !== undefined && <span>{ready.elapsed} elapsed</span>}
							{ready.cost !== undefined && <span>{ready.cost}</span>}
							{ready.reviewedVersion !== undefined && <span>Version {ready.reviewedVersion}</span>}
						</div>
					)
				}
			/>
			{state.status === "loading" && (
				<div aria-busy="true" className="space-y-2">
					<span className="sr-only">Loading review…</span>
					<Skeleton className="h-14 w-full" />
					<Skeleton className="h-14 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert {...state} title="We could not load the review" />
			)}
			{failure !== undefined && (
				<p role="status" className="text-sm font-medium text-destructive">
					{failure}
				</p>
			)}
			{ready?.outcomes !== undefined && (
				<div className="space-y-2">
					<OutcomeStrip
						slots={outcomeSlots(ready.outcomes, renderOutcome)}
						label="Results by outcome"
					/>
					{ready.practiceProgress !== undefined && (
						<p className="text-sm text-muted-foreground">{ready.practiceProgress}</p>
					)}
				</div>
			)}
			{ready !== undefined && (
				<>
					<div className="grid min-w-0 gap-2 sm:grid-cols-3">
						{SECTIONS.map(({ key, label, icon: Icon }) => (
							<Collapsible
								className="contents"
								key={key}
								open={view === key}
								onOpenChange={(open) => setView(open ? key : "evidence")}
							>
								<Card
									flush
									size="sm"
									variant="interactive"
									render={<CollapsibleTrigger aria-label={label} />}
								>
									<span className="flex w-full items-center gap-3 p-4 text-start text-sm">
										<Icon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
										<span className="flex min-w-0 flex-1 flex-col gap-1">
											<span className="font-medium">{label}</span>
											{summaries?.[key] != null && (
												<span className="text-muted-foreground">{summaries[key]}</span>
											)}
										</span>
										<ChevronDownIcon
											aria-hidden
											className="size-4 shrink-0 text-muted-foreground data-[open=true]:rotate-180"
											data-open={view === key}
										/>
									</span>
								</Card>
								<CollapsibleContent className="min-w-0 sm:order-last sm:col-span-3">
									<div className="space-y-4 py-3">
										{key === "workflow" && (
											<WorkflowPanels
												timeline={timeline}
												workflowTab={workflowTab}
												onWorkflowTab={onWorkflowTab}
												workflow={workflow}
											/>
										)}
										{key === "feedback" &&
											(feedback ?? <NoReviewRead>Feedback is unavailable to you.</NoReviewRead>)}
										{key === "changes" &&
											(changes ?? <NoReviewRead>Earlier reviews are unavailable.</NoReviewRead>)}
									</div>
								</CollapsibleContent>
							</Collapsible>
						))}
					</div>
					<ReviewResults
						practices={practices}
						results={results}
						outcome={outcome}
						selectedResult={selectedResult}
						onResult={onResult}
						onClose={() => setView("evidence")}
					/>
				</>
			)}
			{admin}
		</PageLayout>
	);
}

function WorkflowPanels({
	timeline,
	workflow,
	workflowTab,
	onWorkflowTab,
}: Pick<ReviewPageProps, "timeline" | "workflow" | "workflowTab" | "onWorkflowTab">) {
	const mobile = useIsMobile();
	const [selected, setSelected] = useState<"path" | "step">("path");
	const detail = workflow ?? <NoReviewRead>The workflow log is unavailable to you.</NoReviewRead>;
	if (!mobile || timeline === undefined || timeline === false) {
		return (
			<>
				{timeline}
				{detail}
			</>
		);
	}
	return (
		<Tabs
			value={workflowTab ?? selected}
			onValueChange={(tab) => {
				if (tab === "path" || tab === "step") {
					(onWorkflowTab ?? setSelected)(tab);
				}
			}}
		>
			<TabsList aria-label="Workflow" variant="line">
				<TabsTrigger value="path">Path</TabsTrigger>
				<TabsTrigger value="step">Step</TabsTrigger>
			</TabsList>
			<TabsContent value="path">{timeline}</TabsContent>
			<TabsContent value="step">
				<div className="space-y-4">{detail}</div>
			</TabsContent>
		</Tabs>
	);
}

function NoReviewRead({ children }: { children: ReactNode }) {
	return <p className="py-4 text-sm text-muted-foreground">{children}</p>;
}

function ReviewResults({
	practices,
	results,
	outcome,
	selectedResult,
	onResult,
	onClose,
}: Pick<ReviewPageProps, "practices" | "results" | "outcome" | "selectedResult" | "onResult"> & {
	onClose: () => void;
}) {
	const [expanded, showAll] = useState(false);
	const [localResult, pickResult] = useState<string>();
	const selected = onResult === undefined ? localResult : selectedResult;
	const select = onResult ?? pickResult;
	const [by, setBy] = useState<"practice" | "person">("practice");
	const displayed =
		results?.filter((result) => outcome === undefined || result.outcome === outcome) ?? [];
	const grouped =
		new Set(displayed.map((row) => row.context?.subject?.id).filter(Boolean)).size > 1;
	function choose(id: string) {
		if (onResult === undefined) {
			onClose();
		}
		select(id);
	}
	if (results === undefined || results.length === 0 || selected !== undefined) {
		return (
			<div className="min-w-0 space-y-4">
				{selected !== undefined && (
					<Button variant="outline" size="sm" onClick={() => select(undefined)}>
						All results
					</Button>
				)}
				{practices?.(outcome, selected) ?? <NoReviewRead>Evidence is unavailable.</NoReviewRead>}
			</div>
		);
	}
	const sorted = [...displayed].sort(
		(a, b) => Number(b.outcome === "NOT_MET") - Number(a.outcome === "NOT_MET"),
	);
	return (
		<section aria-label="Results" className="min-w-0 space-y-3">
			<div className="flex flex-wrap items-center justify-between gap-2">
				<h2 className="text-base font-semibold">Results</h2>
				{grouped && (
					<SegmentedControl<"practice" | "person">
						aria-label="Group results"
						value={by}
						onValueChange={(value) => {
							if (value !== null) {
								setBy(value);
							}
						}}
					>
						<SegmentedControlItem value="practice">By practice</SegmentedControlItem>
						<SegmentedControlItem value="person">By person</SegmentedControlItem>
					</SegmentedControl>
				)}
			</div>
			{displayed.length === 0 && <p className="text-sm">No results match this outcome.</p>}
			{grouped ? (
				<div key={by} className="divide-y rounded-lg border">
					{groupCaseResults(by === "person" ? displayed : sorted, by).map(([key, group]) => (
						<div key={key} className="px-3 py-1">
							<Collapsible defaultOpen={displayed.length <= 10}>
								<CollapsibleSummary className="w-full">
									<span className="flex flex-1 flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
										<span>{group.label}</span>
										<span className="text-muted-foreground tabular-nums">
											{groupSummary(group.results, by)}
										</span>
									</span>
								</CollapsibleSummary>
								<CollapsibleContent>
									<ResultRows results={group.results} by={by} onSelect={choose} />
								</CollapsibleContent>
							</Collapsible>
						</div>
					))}
				</div>
			) : (
				displayed.length > 0 && (
					<div className="rounded-lg border">
						<ResultRows results={sorted.slice(0, expanded ? undefined : 10)} onSelect={choose} />
					</div>
				)
			)}
			{!grouped && displayed.length > 10 && (
				<Button variant="outline" onClick={() => showAll(!expanded)}>
					{expanded ? "Show fewer results" : `Show all ${displayed.length} results`}
				</Button>
			)}
		</section>
	);
}

function groupSummary(results: ListedReviewResult[], by: "practice" | "person") {
	if (by === "person") {
		return results.length === 1 ? "1 result" : `${results.length} results`;
	}
	return outcomeSlots(countReviewOutcomes(results))
		.filter((slot) => slot.count > 0)
		.map((slot) => `${slot.count} ${slot.def.label.toLowerCase()}`)
		.join(", ");
}

function ResultRows({
	results,
	by,
	onSelect,
}: {
	results: ListedReviewResult[];
	by?: "practice" | "person";
	onSelect: (id: string) => void;
}) {
	return (
		<ul className="divide-y sm:grid sm:grid-cols-[max-content_minmax(0,1fr)_auto]">
			{results.map((result) => {
				const reason = result.summary ?? result.context?.reason;
				const subject = result.context?.subject?.name;
				return (
					<li key={result.id} className="sm:col-span-full sm:grid sm:grid-cols-subgrid">
						<button
							type="button"
							className="grid w-full grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1 px-3 py-3 text-start text-sm hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring sm:col-span-full sm:grid-cols-subgrid"
							onClick={() => onSelect(result.id)}
						>
							<span className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-1 sm:contents">
								<span className="inline-flex sm:row-span-2">
									<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
								</span>
								<span className="font-medium wrap-anywhere sm:col-start-2">
									{by === "practice" ? (subject ?? "Subject unavailable") : result.practiceName}
									{by === undefined && subject !== undefined && (
										<span className="ml-2 font-normal text-muted-foreground">{subject}</span>
									)}
								</span>
							</span>
							{reason != null && (
								<span className="col-start-1 wrap-anywhere text-muted-foreground sm:col-start-2">
									{reason}
								</span>
							)}
							<ChevronRightIcon
								aria-hidden
								className="col-start-2 row-span-2 row-start-1 size-4 text-muted-foreground sm:col-start-3"
							/>
						</button>
					</li>
				);
			})}
		</ul>
	);
}
