import { Link } from "@tanstack/react-router";
import { MilestoneIcon } from "lucide-react";
import { type ReactNode, type SubmitEvent, useState } from "react";

import type { MentoringPlanSummary } from "@/api/types.gen";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Item,
	ItemGroup,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatCalendarDate, formatUtcDayRange } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { andList, hasText } from "@/lib/text";

import { PLAN_STATUS_DEFS, PLAN_WITHOUT_NAME } from "./plan-words";

export interface MentoringPlansPageProps {
	workspaceSlug: string;
	tabs: ReactNode;
	state: PanelState<{ plans: readonly MentoringPlanSummary[] }>;
	/** A new plan is on its way. */
	creating: boolean;
	onCreate: (name: string) => void;
}

function noRecipients(plan: MentoringPlanSummary) {
	return plan.audience === "NAMED_PEOPLE" && plan.people.length === 0;
}

/** Every Mentoring Plan of a workspace, for its admins, with a way to start a new one. */
export function MentoringPlansPage({
	workspaceSlug,
	tabs,
	state,
	creating,
	onCreate,
}: MentoringPlansPageProps) {
	const [filter, setFilter] = useState<"ALL" | "ATTENTION">("ALL");
	const plans = state.status === "ready" ? state.plans : [];
	const blocked = plans.filter((plan) => plan.draftProblems > 0 || noRecipients(plan));
	const visible = filter === "ATTENTION" ? blocked : plans;
	return (
		<PageLayout>
			<PageHeader title="Mentoring" tabs={tabs} />
			{state.status === "loading" && (
				<div
					role="region"
					aria-label="Loading mentoring plans…"
					aria-busy="true"
					className="space-y-3"
				>
					<Skeleton className="h-16 w-full" />
					<Skeleton className="h-16 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="Couldn’t load mentoring plans"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					<div className="flex flex-wrap items-start justify-between gap-3">
						{plans.length > 0 && (
							<FilterToggle
								label="Plans"
								value={filter}
								onChange={setFilter}
								options={[
									{ value: "ALL", label: "All plans" },
									{
										value: "ATTENTION",
										label: `Needs attention (${formatNumber(blocked.length)})`,
									},
								]}
							/>
						)}
						{state.plans.length < 100 && (
							<Collapsible defaultOpen={state.plans.length === 0}>
								<CollapsibleSummary>Add a plan</CollapsibleSummary>
								<CollapsibleContent keepMounted>
									<CreatePlan creating={creating} onCreate={onCreate} />
								</CollapsibleContent>
							</Collapsible>
						)}
					</div>
					{plans.length > 0 && visible.length === 0 && (
						<p className="text-sm text-muted-foreground">No plans need attention.</p>
					)}
					{plans.length === 0 && (
						<EmptyState
							icon={<MilestoneIcon />}
							title="No mentoring plans yet"
							description="Create a plan to set milestones for your workspace. Only workspace admins can see drafts."
							headingLevel={2}
						/>
					)}
					{visible.length > 0 && (
						<ItemGroup render={<ul />} variant="outline" aria-label="Mentoring plans">
							{visible.map((plan) => (
								<li key={plan.id}>
									<PlanItem workspaceSlug={workspaceSlug} plan={plan} />
								</li>
							))}
						</ItemGroup>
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
				data-agent-confirm="Creates a draft mentoring plan with this name in this workspace."
			>
				{creating ? "Creating…" : "Create plan"}
			</Button>
		</form>
	);
}

function PlanItem({ workspaceSlug, plan }: { workspaceSlug: string; plan: MentoringPlanSummary }) {
	const current = plan.published;
	const title = current?.name ?? plan.name;
	const milestones = current?.milestones ?? plan.draftMilestones;
	const dates = planDates(
		current?.startsOn ?? plan.draftStartsOn,
		current?.endsOn ?? plan.draftEndsOn,
	);
	const nobody = noRecipients(plan);
	return (
		<Item
			variant="row"
			className="grid items-start gap-1.5 sm:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_8rem] sm:gap-4"
			render={
				<Link
					to="/w/$workspaceSlug/admin/mentoring-plans/$planId"
					params={{ workspaceSlug, planId: plan.id }}
				/>
			}
		>
			<ItemContent className="min-w-0">
				<ItemTitle className="wrap-anywhere">
					{hasText(title) ? title : PLAN_WITHOUT_NAME}
				</ItemTitle>
				{nobody ? (
					<span className="text-sm text-warning">No one selected</span>
				) : (
					<ItemDescription data-agent-hidden>
						{plan.audience === "WORKSPACE"
							? "Whole workspace"
							: andList.format(plan.people.map((person) => person.name))}
					</ItemDescription>
				)}
				{plan.draftProblems > 0 && (
					<span className="text-xs text-muted-foreground">
						{formatNumber(plan.draftProblems)} {plan.draftProblems === 1 ? "problem" : "problems"}{" "}
						in the draft
					</span>
				)}
			</ItemContent>
			<ItemContent className="min-w-0">
				{hasText(dates) && <span className="text-sm">{dates}</span>}
				{milestones !== undefined && milestones > 0 && (
					<ItemDescription>
						{formatNumber(milestones)} {milestones === 1 ? "milestone" : "milestones"}
					</ItemDescription>
				)}
			</ItemContent>
			<ItemActions className="ms-0 sm:flex-col sm:items-start">
				<StatusBadge def={definitionFor(PLAN_STATUS_DEFS, plan.status)} />
				<span className="text-xs text-muted-foreground">
					Changed <RelativeTime value={plan.updatedAt} tooltip={false} />
				</span>
			</ItemActions>
		</Item>
	);
}

function planDates(startsOn?: string, endsOn?: string) {
	const start = asDate(startsOn);
	const end = asDate(endsOn);
	if (start && end && start <= end) {
		return formatUtcDayRange(start, end);
	}
	if (start) {
		return `Starts ${formatCalendarDate(start)}`;
	}
	return end && `Ends ${formatCalendarDate(end)}`;
}
