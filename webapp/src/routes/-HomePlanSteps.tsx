import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	completeOwnMilestoneMutation,
	getMentoringPlanOptions,
	listMyHomePlansQueryKey,
	undoOwnMilestoneCompletionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { HomePlan } from "@/api/types.gen";
import { UpcomingStep } from "@/areas/mentor/home/HomePage";
import { dateText, milestonesOf, nearDateText } from "@/areas/mentor/plans/own-plan";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useNow } from "@/hooks/use-now";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

import { PlanStepLink, useSeenPlans } from "./-HomePlans";

export function NearestPlanStep({ rows }: { rows: readonly HomePlan[] }) {
	const first = rows.find(
		({ state, plan, nextMilestone }) =>
			state === "RUNNING" && plan.inAudience && nextMilestone !== undefined,
	);
	if (first === undefined) {
		return null;
	}
	const step = milestonesOf(first.plan).find(({ milestone }) => milestone === first.nextMilestone);
	if (step === undefined) {
		return null;
	}
	return (
		<UpcomingStep>
			<PlanStepLink
				row={first}
				label={[dateText(step.date), step.name, first.plan.plan.name, first.workspace.name]
					.filter(hasText)
					.join(" · ")}
			/>
		</UpcomingStep>
	);
}

function ContactPlan({ row, showWorkspace }: { row: HomePlan; showWorkspace: boolean }) {
	const membership = useQuery(workspaceMembershipQueryOptions(row.workspace.slug));
	const isWorkspaceAdmin = hasMinimumWorkspaceRole(membership.data?.role, "ADMIN");
	const { data: people } = useQuery({
		...getMentoringPlanOptions({
			path: { workspaceSlug: row.workspace.slug, planId: row.plan.id },
		}),
		enabled: isWorkspaceAdmin,
		retry: false,
		select: (plan) =>
			plan.audience === "NAMED_PEOPLE" && plan.publishedVersion === row.plan.publishedVersion
				? plan.people.length
				: undefined,
	});
	const audience =
		isWorkspaceAdmin && people !== undefined
			? ` · ${people} ${people === 1 ? "person" : "people"}`
			: "";
	return (
		<li className="p-3 text-sm">
			<PlanStepLink
				row={row}
				label={`${row.plan.plan.name ?? "Open plan"}${audience} · You are the person to ask${showWorkspace ? ` · ${row.workspace.name}` : ""}`}
			/>
		</li>
	);
}

export function HomePlanSteps({
	rows,
	showWorkspace,
}: {
	rows: readonly HomePlan[];
	showWorkspace: boolean;
}) {
	const today = new Date(useNow());
	const [recent, setRecent] = useState<
		Record<string, { row: HomePlan; step: string; doneAt: Date }>
	>({});
	const queryClient = useQueryClient();
	const contacts = rows.filter(({ plan }) => plan.youAreContact && !plan.inAudience);
	const running = rows.filter(({ state, plan }) => state === "RUNNING" && plan.inAudience);
	const displayed = running.filter(({ plan, nextMilestone }) => {
		const completed = recent[plan.id];
		return completed === undefined || completed.step !== nextMilestone;
	});
	const [shownWithoutSteps, setShownWithoutSteps] = useState<ReadonlySet<string>>(() => new Set());
	const withoutSteps = rows.filter(
		({ plan, state, nextMilestone }) =>
			plan.inAudience &&
			(state === "PAST" || nextMilestone === undefined) &&
			recent[plan.id] === undefined,
	);
	const added = withoutSteps
		.filter(({ plan }) => plan.homeNew)
		.map(({ plan }) => `${plan.id}/${plan.publishedVersion}`)
		.filter((key) => !shownWithoutSteps.has(key));
	const displayedWithoutSteps = withoutSteps.filter(
		({ plan }) => plan.homeNew || shownWithoutSteps.has(`${plan.id}/${plan.publishedVersion}`),
	);
	if (added.length > 0) {
		setShownWithoutSteps(new Set([...shownWithoutSteps, ...added]));
	}
	useSeenPlans([...displayed, ...contacts, ...displayedWithoutSteps]);

	const complete = useMutation({
		...completeOwnMilestoneMutation(),
		onSuccess: async (plan, { path }) => {
			const changed = plan.ownMilestones.find(({ milestone }) => milestone === path.milestone);
			const row = rows.find(
				(entry) => entry.workspace.slug === path.workspaceSlug && entry.plan.id === path.planId,
			);
			if (row && changed?.doneAt) {
				const { doneAt } = changed;
				setRecent((previous) => ({
					...previous,
					[plan.id]: { row, step: changed.milestone, doneAt },
				}));
			}
			await queryClient.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
		},
		onError: (error) =>
			toast.error(problemDetailOf(error, "We could not mark the step done. Try again.")),
	});
	const undo = useMutation({
		...undoOwnMilestoneCompletionMutation(),
		onSuccess: async (_, { path }) => {
			await queryClient.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
			setRecent((previous) =>
				Object.fromEntries(Object.entries(previous).filter(([id]) => id !== path.planId)),
			);
		},
		onError: (error) =>
			toast.error(problemDetailOf(error, "We could not take back the change. Try again.")),
	});

	return (
		<>
			{displayed.length === 0 &&
				displayedWithoutSteps.length === 0 &&
				Object.keys(recent).length === 0 &&
				contacts.length === 0 && (
					<p className="text-sm text-muted-foreground">
						Your next steps appear when a plan is published for you.
					</p>
				)}
			<ul className="divide-y rounded-lg border empty:hidden">
				{displayed.map((row) => {
					const step = milestonesOf(row.plan).find(
						({ milestone }) => milestone === row.nextMilestone,
					);
					const path = {
						workspaceSlug: row.workspace.slug,
						planId: row.plan.id,
						milestone: step?.milestone ?? "",
					};
					return (
						<li key={row.plan.id} className="flex items-start justify-between gap-3 p-3">
							<div className="min-w-0 space-y-0.5 text-sm">
								{step && <p className="font-medium">{step.name}</p>}
								<p className="text-muted-foreground">
									{step && <>{nearDateText(step.date, today)} · </>}
									<PlanStepLink row={row} label={row.plan.plan.name ?? "Open plan"} />
									{showWorkspace && ` · ${row.workspace.name}`}
									{row.plan.homeNew && <Badge className="ms-2">New</Badge>}
								</p>
								{row.plan.contactName !== undefined && (
									<p className="text-muted-foreground">Person to ask: {row.plan.contactName}</p>
								)}
							</div>
							{step && (
								<Button
									variant="outline"
									size="sm"
									pending={complete.isPending && complete.variables.path.planId === row.plan.id}
									aria-label={`Done: ${step.name}`}
									onClick={() => complete.mutate({ path })}
								>
									Done
								</Button>
							)}
						</li>
					);
				})}
				{Object.values(recent).map(({ row, step, doneAt }) => (
					<li
						key={`${row.plan.id}/${step}/done`}
						className="flex items-center justify-between gap-3 p-3 text-sm"
					>
						<span>
							{milestonesOf(row.plan).find(({ milestone }) => milestone === step)?.name} · Done
						</span>
						<Button
							variant="ghost"
							size="sm"
							pending={undo.isPending}
							onClick={() =>
								undo.mutate({
									path: { workspaceSlug: row.workspace.slug, planId: row.plan.id, milestone: step },
									query: { doneAt },
								})
							}
						>
							Undo
						</Button>
					</li>
				))}
				{displayedWithoutSteps.map((row) => (
					<li key={row.plan.id} className="space-y-0.5 p-3 text-sm">
						<PlanStepLink row={row} label={row.plan.plan.name ?? "Open plan"} />
						{showWorkspace && (
							<span className="ms-2 text-muted-foreground">{row.workspace.name}</span>
						)}
						<p className="text-muted-foreground">New plan · No open steps</p>
					</li>
				))}
				{contacts.map((row) => (
					<ContactPlan key={row.plan.id} row={row} showWorkspace={showWorkspace} />
				))}
			</ul>
		</>
	);
}
