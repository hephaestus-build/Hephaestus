import { type ReactElement, type ReactNode, useState } from "react";

import {
	ChevronRightIcon,
	HistoryIcon,
	ListChecksIcon,
	RouteIcon,
	SendIcon,
	GanttChartIcon,
} from "lucide-react";
import type {
	ItemRef,
	ReviewRef,
	ReviewResultCounts,
	ReviewTraceResult,
	ReviewUsage,
} from "@/api/types.gen";
import { WorkIdentity } from "@/components/patterns/content/WorkIdentity";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemGroup, Item, ItemTitle, ItemDescription, ItemContent } from "@/components/ui/item";
import { formatNumber } from "@/lib/numbers";

import {
	countReviewOutcomes,
	type OutcomeFilter,
	outcomeSlots,
} from "@/components/practice-vocabulary/review-outcome-counts";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";

import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsList, TabsTrigger, TabsContent } from "@/components/ui/tabs";
import { useIsMobile } from "@/hooks/use-mobile";
import { useNow } from "@/hooks/use-now";
import { formatCalendarDate, formatDayTime } from "@/lib/dates";

import type { PanelState } from "@/lib/panel-state";
import { groupCaseResults, type CaseResultSummary } from "./review-case-model";

const START_REASONS = {
	EVENT: "Started by activity on the work",
	REQUEST: "Started on request",
	SCHEDULE: "Started on schedule",
	BACKFILL: "Started while importing earlier work",
	TRIAL: "Started as a practice trial",
} satisfies Record<ReviewRef["origin"], string>;

export type ReviewView = "evidence" | "trace" | "workflow" | "feedback" | "changes";
export type ListedReviewResult = CaseResultSummary &
	Partial<Pick<ReviewTraceResult, "summary" | "places" | "problems">>;

export interface ReviewPageProps {
	summaries?: Partial<Record<Exclude<ReviewView, "evidence">, ReactNode>>;
	trace?: ReactNode;
	resultLimit?: ReactNode;
	unanswered?: ReactNode;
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
				usage?: Pick<ReviewUsage, "calls" | "inputTokens" | "outputTokens">;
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
	trace,
	resultLimit,
	unanswered,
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
	const requested = controlledView ?? localView;
	const view = requested === "trace" && trace == null ? "evidence" : requested;
	const setView = onViewChange ?? setLocalView;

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
						<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
							{item &&
								(work ? (
									<InlineLink render={work}>
										<WorkIdentity item={item} />
									</InlineLink>
								) : (
									<WorkIdentity item={item} />
								))}
							{ready.source !== undefined && <span>{ready.source}</span>}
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
			{state.status === "error" && <QueryErrorAlert {...state} title="Couldn’t load the review" />}
			{failure !== undefined && (
				<p role="status" className="text-sm font-medium text-destructive">
					{failure}
				</p>
			)}
			{ready && (
				<>
					<ReviewFacts
						ready={ready}
						showDuration={view !== "workflow" || timeline === undefined || timeline === false}
					/>
					<Tabs<ReviewView>
						value={view}
						onValueChange={(next) => {
							if (next !== null) {
								setView(next);
							}
						}}
					>
						<TabsList aria-label="Review" variant="line">
							<TabsTrigger value="evidence">
								<ListChecksIcon aria-hidden />
								Results
							</TabsTrigger>
							{trace != null && (
								<TabsTrigger value="trace">
									<RouteIcon aria-hidden />
									Trace
								</TabsTrigger>
							)}
							<TabsTrigger value="workflow">
								<GanttChartIcon aria-hidden />
								Timeline
							</TabsTrigger>
							<TabsTrigger value="feedback">
								<SendIcon aria-hidden />
								Delivery
							</TabsTrigger>
							<TabsTrigger value="changes">
								<HistoryIcon aria-hidden />
								Changes
							</TabsTrigger>
						</TabsList>
						<TabsContent value="evidence">
							<div className="space-y-4">
								{ready.outcomes && (
									<OutcomeStrip
										slots={outcomeSlots(ready.outcomes, renderOutcome)}
										label="Results by outcome"
									/>
								)}
								{ready.practiceProgress != null && (
									<p className="text-sm text-muted-foreground">{ready.practiceProgress}</p>
								)}
								{resultLimit}
								<ReviewResults
									practices={practices}
									results={results}
									outcome={outcome}
									selectedResult={selectedResult}
									onResult={onResult}
								/>
								{selectedResult === undefined && outcome === undefined && unanswered}
							</div>
						</TabsContent>
						{trace != null && <TabsContent value="trace">{trace}</TabsContent>}
						<TabsContent value="workflow">
							<div className="space-y-4">
								{summaries?.workflow != null && (
									<p className="text-muted-foreground">{summaries.workflow}</p>
								)}
								<WorkflowPanels
									timeline={timeline}
									workflowTab={workflowTab}
									onWorkflowTab={onWorkflowTab}
									workflow={workflow}
								/>
							</div>
						</TabsContent>
						<TabsContent value="feedback">
							<div className="space-y-4">
								{summaries?.feedback != null && <p className="font-medium">{summaries.feedback}</p>}
								{feedback ?? <NoReviewRead>Feedback is unavailable to you.</NoReviewRead>}
							</div>
						</TabsContent>
						<TabsContent value="changes">
							<div className="space-y-4">
								{summaries?.changes != null && <p className="font-medium">{summaries.changes}</p>}
								{changes ?? <NoReviewRead>Earlier reviews are unavailable.</NoReviewRead>}
							</div>
						</TabsContent>
					</Tabs>
				</>
			)}
			{admin}
		</PageLayout>
	);
}

function ReviewFacts({
	ready,
	showDuration,
}: {
	showDuration: boolean;
	ready: Extract<ReviewPageProps["state"], { status: "ready" }>;
}) {
	const now = useNow();
	return (
		<DescriptionList variant="grid" className="flex flex-wrap">
			<DescriptionListRow label="Created">
				<time dateTime={ready.createdAt.toISOString()} title={formatCalendarDate(ready.createdAt)}>
					{formatDayTime(ready.createdAt, new Date(now))}
				</time>
			</DescriptionListRow>
			{(ready.startedBy !== undefined || ready.origin !== undefined) && (
				<DescriptionListRow label="Trigger">
					{ready.startedBy ??
						(ready.origin !== undefined &&
							definitionFor(START_REASONS, ready.origin, "Start reason unavailable"))}
				</DescriptionListRow>
			)}
			{showDuration && ready.elapsed !== undefined && (
				<DescriptionListRow label="Duration">{ready.elapsed}</DescriptionListRow>
			)}
			{ready.files !== undefined && (
				<DescriptionListRow label="Coverage">{ready.files}</DescriptionListRow>
			)}
			{ready.usage && (
				<>
					<DescriptionListRow label="Model calls">
						{formatNumber(ready.usage.calls)}
					</DescriptionListRow>
					<DescriptionListRow label="Input tokens">
						{formatNumber(ready.usage.inputTokens)}
					</DescriptionListRow>
					<DescriptionListRow label="Output tokens">
						{formatNumber(ready.usage.outputTokens)}
					</DescriptionListRow>
				</>
			)}
			{ready.cost !== undefined && (
				<DescriptionListRow label="Cost">{ready.cost}</DescriptionListRow>
			)}
		</DescriptionList>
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
	const detail =
		workflow ??
		(timeline !== undefined && timeline !== false ? (
			<NoReviewRead>Select a step to see its details.</NoReviewRead>
		) : (
			<NoReviewRead>The workflow log is unavailable to you.</NoReviewRead>
		));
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
}: Pick<ReviewPageProps, "practices" | "results" | "outcome" | "selectedResult" | "onResult">) {
	const [expanded, showAll] = useState(false);
	const [localResult, pickResult] = useState<string>();
	const selected = onResult === undefined ? localResult : selectedResult;
	const select = onResult ?? pickResult;
	const [by, setBy] = useState<"practice" | "person">("practice");
	const displayed =
		results?.filter((result) => outcome === undefined || result.outcome === outcome) ?? [];
	const grouped =
		new Set(displayed.map((row) => row.context?.subject?.id).filter(Boolean)).size > 1;
	if (results === undefined || results.length === 0 || selected !== undefined) {
		return (
			<div className="min-w-0 space-y-4">
				{selected !== undefined && (
					<Button variant="outline" size="sm" onClick={() => select(undefined)}>
						All results
					</Button>
				)}
				{selected !== undefined &&
				results !== undefined &&
				!displayed.some((row) => row.id === selected) ? (
					<NoReviewRead>This result isn’t available in this list.</NoReviewRead>
				) : (
					(practices?.(outcome, selected) ?? <NoReviewRead>Evidence is unavailable.</NoReviewRead>)
				)}
			</div>
		);
	}
	const sorted = [...displayed].sort(
		(a, b) => Number(b.outcome === "NOT_MET") - Number(a.outcome === "NOT_MET"),
	);
	return (
		<section aria-label="Results" className="min-w-0 space-y-3">
			<div className="flex flex-wrap items-center justify-between gap-2 empty:hidden">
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
									<ResultRows results={group.results} by={by} onSelect={select} />
								</CollapsibleContent>
							</Collapsible>
						</div>
					))}
				</div>
			) : (
				displayed.length > 0 && (
					<ResultRows results={sorted.slice(0, expanded ? undefined : 10)} onSelect={select} />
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
		<ItemGroup render={<ul />} variant={by ? "default" : "outline"} className="gap-0">
			{results.map((result) => {
				const reason = result.summary ?? result.context?.reason;
				const subject = result.context?.subject?.name;
				const location = result.places?.find((place) => place.path !== null);
				const count = result.problems?.length ?? 0;
				return (
					<li key={result.id}>
						<Item
							variant="interactive"
							render={<button type="button" onClick={() => onSelect(result.id)} />}
						>
							<ItemContent>
								<ItemTitle>
									<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
									{by === "practice" ? (subject ?? "Subject unavailable") : result.practiceName}
									{by === undefined && subject != null && (
										<span className="font-normal text-muted-foreground">{subject}</span>
									)}
								</ItemTitle>
								{reason != null && <ItemDescription>{reason}</ItemDescription>}
								{(location !== undefined || count > 0) && (
									<ItemDescription className="flex flex-wrap gap-x-3">
										{location && (
											<span>
												{location.path}
												{location.startLine != null && `:${location.startLine}`}
											</span>
										)}
										{count > 0 && <span>{count === 1 ? "1 problem" : `${count} problems`}</span>}
									</ItemDescription>
								)}
							</ItemContent>
							<ChevronRightIcon aria-hidden className="size-4 text-muted-foreground" />
						</Item>
					</li>
				);
			})}
		</ItemGroup>
	);
}
