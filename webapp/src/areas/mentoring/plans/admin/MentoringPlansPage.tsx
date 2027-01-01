import { Link } from "@tanstack/react-router";
import { type ReactNode, type SubmitEvent, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import type { MentoringPlanSummary } from "@/api/types.gen";
import { MentoringIcon } from "@/components/icons/concept-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { PLAN_STATUS_DEFS, PLAN_WITHOUT_NAME } from "./plan-words";

export interface MentoringPlansPageProps {
	/** The way back to the admin's own plans, where they have some. */
	back?: ReactNode;
	workspaceSlug: string;
	state: PanelState<{ plans: readonly MentoringPlanSummary[] }>;
	/** A new plan is on its way. */
	creating: boolean;
	onCreate: (name: string) => void;
}

/** Every Mentoring Plan of a workspace, for its admins, with a way to start a new one. */
export function MentoringPlansPage({
	back,
	workspaceSlug,
	state,
	creating,
	onCreate,
}: MentoringPlansPageProps) {
	return (
		<PageLayout>
			<PageHeader
				back={back}
				title={PAGE_LABELS["mentoring-plans"]}
				description="Set goals and milestones for selected members or the whole workspace."
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading mentoring plans">
					<div className="space-y-3">
						<Skeleton className="h-16 w-full" />
						<Skeleton className="h-16 w-full" />
					</div>
				</LoadingRegion>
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
					<CreatePlan creating={creating} onCreate={onCreate} />
					{state.plans.length === 0 ? (
						<EmptyState
							icon={<MentoringIcon />}
							title="No mentoring plans yet"
							headingLevel={2}
							description="Only workspace admins can see drafts."
						/>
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
				<Link
					to="/w/$workspaceSlug/admin/mentoring-plans/$planId"
					params={{ workspaceSlug, planId: plan.id }}
				/>
			}
		>
			<ItemContent className="min-w-0">
				<ItemTitle className="wrap-anywhere">
					{hasText(plan.name) ? plan.name : PLAN_WITHOUT_NAME}
				</ItemTitle>
				<ItemDescription>
					{plan.audience === "WORKSPACE" ? "For the whole workspace" : "For named people"}. Changed{" "}
					<RelativeTime value={plan.updatedAt} tooltip={false} />.
				</ItemDescription>
			</ItemContent>
			<ItemActions>
				<StatusBadge def={definitionFor(PLAN_STATUS_DEFS, plan.status)} />
			</ItemActions>
		</Item>
	);
}
