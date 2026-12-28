import { Link } from "@tanstack/react-router";
import { MilestoneIcon } from "lucide-react";
import { type SubmitEvent, useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { MentoringPlanSummary } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatCalendarDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { PLAN_STATUS_DEFS, PLAN_WITHOUT_NAME } from "./plan-words";

export interface MentoringPlansPageProps {
	workspaceSlug: string;
	state: PanelState<{ plans: readonly MentoringPlanSummary[] }>;
	/** A new plan is on its way. */
	creating: boolean;
	onCreate: (name: string) => void;
}

/** Every Mentoring Plan of a workspace, for its admins, with a way to start a new one. */
export function MentoringPlansPage({
	workspaceSlug,
	state,
	creating,
	onCreate,
}: MentoringPlansPageProps) {
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["mentoring-plans"]}
				description="Only workspace admins see drafts."
			/>
			{state.status === "loading" && (
				<div
					role="region"
					aria-label="Loading mentoring plans"
					aria-busy="true"
					className="space-y-3"
				>
					<Skeleton className="h-16 w-full" />
					<Skeleton className="h-16 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load mentoring plans"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{state.plans.length < 100 && (
						<Collapsible>
							<CollapsibleSummary>Add a plan</CollapsibleSummary>
							<CollapsibleContent keepMounted>
								<CreatePlan creating={creating} onCreate={onCreate} />
							</CollapsibleContent>
						</Collapsible>
					)}
					{state.plans.length === 0 ? (
						<EmptyState icon={<MilestoneIcon />} title="No mentoring plans yet" headingLevel={2} />
					) : (
						<ul aria-label="Mentoring plans" className="flex flex-col gap-3">
							{state.plans.map((plan) => (
								<li key={plan.id}>
									<PlanItem workspaceSlug={workspaceSlug} plan={plan} />
								</li>
							))}
						</ul>
					)}
				</>
			)}
		</PageLayout>
	);
}

function CreatePlan({
	creating,
	onCreate,
}: Pick<MentoringPlansPageProps, "creating" | "onCreate">) {
	const [name, setName] = useState("");
	const given = name.trim();
	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (hasText(given) && !creating) {
			onCreate(given);
		}
	}
	return (
		<form onSubmit={submit} className="flex flex-wrap items-end gap-2">
			<Field className="w-full sm:w-64">
				<FieldLabel>Plan name</FieldLabel>
				<Input value={name} onChange={(event) => setName(event.target.value)} />
			</Field>
			<Button
				type="submit"
				pending={creating}
				disabled={!hasText(given)}
				data-agent-confirm="Creates the draft of a Mentoring Plan with this name in this workspace."
			>
				{creating ? "Creating…" : "Create plan"}
			</Button>
		</form>
	);
}

function PlanItem({ workspaceSlug, plan }: { workspaceSlug: string; plan: MentoringPlanSummary }) {
	return (
		<Item
			variant="outline"
			render={
				<Link to="/w/$workspaceSlug/plans/$planId" params={{ workspaceSlug, planId: plan.id }} />
			}
		>
			<ItemContent className="min-w-0">
				<ItemTitle className="wrap-anywhere">
					{hasText(plan.name) ? plan.name : PLAN_WITHOUT_NAME}
				</ItemTitle>
				<ItemDescription className="flex flex-wrap gap-x-2 gap-y-1">
					<span>
						{plan.audience === "WORKSPACE" ? "For the whole workspace" : "For named people"}
					</span>
					{plan.draftMilestones !== undefined && (
						<span>
							· {formatNumber(plan.draftMilestones)}{" "}
							{plan.draftMilestones === 1 ? "milestone" : "milestones"} in the draft
						</span>
					)}
					<span>
						· Changed <RelativeTime value={plan.updatedAt} tooltip={false} />
					</span>
				</ItemDescription>
				{(plan.draftStartsOn !== undefined || plan.draftEndsOn !== undefined) && (
					<ItemDescription>{draftDates(plan.draftStartsOn, plan.draftEndsOn)}</ItemDescription>
				)}
			</ItemContent>
			<ItemActions>
				<StatusBadge def={definitionFor(PLAN_STATUS_DEFS, plan.status)} />
			</ItemActions>
		</Item>
	);
}

function draftDates(startsOn?: string, endsOn?: string) {
	const start = asDate(startsOn);
	const end = asDate(endsOn);
	if (start !== undefined && end !== undefined) {
		return `Draft dates · ${formatCalendarDate(start)} to ${formatCalendarDate(end)}`;
	}
	if (start !== undefined) {
		return `Draft starts ${formatCalendarDate(start)}`;
	}
	return end === undefined ? undefined : `Draft ends ${formatCalendarDate(end)}`;
}
