import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import {
	completeOwnMilestoneMutation,
	getMyHomeActivityQueryKey,
	listMyHomePlansQueryKey,
	markOwnPlanSeenMutation,
	undoOwnMilestoneCompletionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { HomePlan, HomePlans } from "@/api/types.gen";
import { dateText, milestonesOf } from "@/areas/mentor/plans/own-plan";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function PlanStepLink({ row, label }: { row: HomePlan; label: string }) {
	return (
		<InlineLink
			render={
				<Link
					to="/w/$workspaceSlug/plans/$planId"
					params={{ workspaceSlug: row.workspace.slug, planId: row.plan.id }}
					search={{ step: row.nextMilestone ?? undefined }}
				/>
			}
		>
			{label}
		</InlineLink>
	);
}

export function useSeenPlans(rows: readonly HomePlan[]) {
	const queryClient = useQueryClient();
	const mark = useMutation(markOwnPlanSeenMutation()).mutateAsync;
	useEffect(() => {
		const publications = rows.filter(({ plan }) => plan.homeNew);
		if (publications.length === 0) {
			return;
		}
		void Promise.allSettled(
			publications.map(async ({ workspace, plan }) => {
				await mark({
					path: { workspaceSlug: workspace.slug, planId: plan.id, version: plan.publishedVersion },
				});
				return `${plan.id}/${plan.publishedVersion}`;
			}),
		).then((results) => {
			const seen = new Set(
				results.flatMap((result) => (result.status === "fulfilled" ? [result.value] : [])),
			);
			if (seen.size > 0) {
				queryClient.setQueryData<HomePlans>(
					listMyHomePlansQueryKey(),
					(current) =>
						current && {
							...current,
							plans: current.plans.map((row) =>
								seen.has(`${row.plan.id}/${row.plan.publishedVersion}`)
									? { ...row, plan: { ...row.plan, homeNew: false } }
									: row,
							),
						},
				);
				void queryClient.invalidateQueries({ queryKey: getMyHomeActivityQueryKey() });
			}
		});
	}, [rows, mark, queryClient]);
}

export function HomePlanSteps({
	rows,
	showWorkspace,
}: {
	rows: readonly HomePlan[];
	showWorkspace: boolean;
}) {
	const [recent, setRecent] = useState<
		Record<string, { row: HomePlan; step: string; doneAt: Date }>
	>({});
	const queryClient = useQueryClient();
	const contacts = rows.filter(({ plan }) => plan.youAreContact && !plan.inAudience);
	const running = rows.filter(({ state, plan }) => state === "RUNNING" && plan.inAudience);
	const displayed = running.filter(({ plan }) => recent[plan.id] === undefined);
	useSeenPlans([...displayed, ...contacts]);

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
			{displayed.length === 0 && Object.keys(recent).length === 0 && contacts.length === 0 && (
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
									{step && <>{dateText(step.date)} · </>}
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
					<li key={row.plan.id} className="flex items-center justify-between gap-3 p-3 text-sm">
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
				{contacts.map((row) => (
					<li key={row.plan.id} className="space-y-0.5 p-3 text-sm">
						<PlanStepLink row={row} label={row.plan.plan.name ?? "Open plan"} />
						<p className="text-muted-foreground">
							You are the person to ask{showWorkspace && ` · ${row.workspace.name}`}.
						</p>
					</li>
				))}
			</ul>
		</>
	);
}
