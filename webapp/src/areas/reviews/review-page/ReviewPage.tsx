import { type ReactElement, type ReactNode, useState } from "react";

import type { ItemRef, ReviewRef, ReviewResultCounts } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { formatCalendarDate, formatDateTime } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";

const VIEW_NAMES = {
	evidence: "Evidence",
	workflow: "Workflow",
	feedback: "Feedback",
	changes: "Changes",
} as const;

const OUTCOMES = [
	{ key: "met", value: "MET" },
	{ key: "notMet", value: "NOT_MET" },
	{ key: "couldNotDetermine", value: "COULD_NOT_DETERMINE" },
	{ key: "doesNotApply", value: "DOES_NOT_APPLY" },
] as const;

export function outcomeSlots(
	counts: ReviewResultCounts,
	link?: (outcome: OutcomeFilter) => ReactElement | undefined,
) {
	return OUTCOMES.map(({ key, value }) => ({
		key,
		count: counts[key],
		def: definitionFor(OUTCOME_DEFS, value),
		link: link?.(value),
	}));
}

export type ReviewView = keyof typeof VIEW_NAMES;
export type OutcomeFilter = (typeof OUTCOMES)[number]["value"];

export interface ReviewPageProps {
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
				outcomes?: ReviewResultCounts;
		  }>;
	back: ReactNode;
	work?: ReactElement;
	actions?: ReactElement;
	admin?: ReactNode;
	view?: ReviewView;
	onViewChange?: (view: ReviewView) => void;
	outcome?: OutcomeFilter;
	renderOutcome?: (outcome: OutcomeFilter) => ReactElement;
	practices?: (outcome: OutcomeFilter | undefined) => ReactNode;
	workflow?: ReactNode;
	feedback?: ReactNode;
	changes?: ReactNode;
	report?: ReactNode;
}

export function ReviewPage({
	state,
	back,
	work,
	actions,
	admin,
	view: controlledView,
	onViewChange,
	outcome,
	renderOutcome,
	practices,
	workflow,
	feedback,
	changes,
	report,
}: ReviewPageProps) {
	const [localView, setLocalView] = useState<ReviewView>("evidence");
	const view = controlledView ?? localView;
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
						<div className="flex flex-wrap gap-x-3 gap-y-1">
							{item?.title !== undefined && work && (
								<InlineLink render={work}>{itemName(item)}</InlineLink>
							)}
							<time dateTime={ready.createdAt.toISOString()}>
								{item === undefined
									? formatCalendarDate(ready.createdAt)
									: formatDateTime(ready.createdAt)}
							</time>
							{ready.source !== undefined && <span>{ready.source}</span>}
							{ready.reviewedVersion !== undefined && <span>Version {ready.reviewedVersion}</span>}
							{ready.files !== undefined && <span>{ready.files}</span>}
							{ready.startedBy ??
								(ready.origin !== undefined &&
									definitionFor(REVIEW_ORIGIN_DEFS, ready.origin).label)}
							{ready.elapsed !== undefined && <span>{ready.elapsed} elapsed</span>}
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
			{ready?.outcomes !== undefined && (
				<OutcomeStrip
					slots={outcomeSlots(ready.outcomes, renderOutcome)}
					label="Results by outcome"
				/>
			)}
			{ready !== undefined && (
				<Tabs<ReviewView>
					value={view}
					onValueChange={(next) => {
						if (next !== null) {
							setView(next);
						}
					}}
				>
					<TabsList aria-label="Review views" variant="line">
						{Object.entries(VIEW_NAMES).map(([key, name]) => (
							<TabsTrigger key={key} value={key}>
								{name}
							</TabsTrigger>
						))}
					</TabsList>
					<TabsContent value="evidence">
						{report ?? practices?.(outcome) ?? (
							<NoReviewRead>Evidence is unavailable.</NoReviewRead>
						)}
					</TabsContent>
					<TabsContent value="workflow">
						{workflow ?? <NoReviewRead>The workflow log is unavailable to you.</NoReviewRead>}
					</TabsContent>
					<TabsContent value="feedback">
						{feedback ?? <NoReviewRead>Feedback is unavailable to you.</NoReviewRead>}
					</TabsContent>
					<TabsContent value="changes">
						{changes ?? <NoReviewRead>Earlier reviews are unavailable.</NoReviewRead>}
					</TabsContent>
				</Tabs>
			)}
			{admin}
		</PageLayout>
	);
}

function NoReviewRead({ children }: { children: ReactNode }) {
	return <p className="py-4 text-sm text-muted-foreground">{children}</p>;
}
