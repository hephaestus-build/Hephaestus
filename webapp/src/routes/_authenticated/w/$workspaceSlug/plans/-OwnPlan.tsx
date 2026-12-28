import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import {
	completeOwnMilestoneMutation,
	getOwnMentoringPlanOptions,
	leaveMentoringPlanContactMutation,
	listMyHomePlansQueryKey,
	markOwnPlanSeenMutation,
	setOwnMilestoneMutation,
	undoOwnMilestoneCompletionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OwnMentoringPlan } from "@/api/types.gen";
import { MoveMilestoneDialog } from "@/areas/mentor/plans/MoveMilestoneDialog";
import { milestonesOf } from "@/areas/mentor/plans/own-plan";
import {
	OwnMentoringPlanSections,
	OwnMentoringPlansPage,
	type OwnMentoringPlansReady,
	type OwnMilestoneChange,
} from "@/areas/mentor/plans/OwnMentoringPlansPage";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { panelState, readRetry } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const onError = (error: unknown) =>
	toast.error("We could not save your change", { description: problemDetailOf(error) });

export function OwnPlan({
	workspaceSlug,
	planId,
	step,
	embedded = false,
}: {
	workspaceSlug: string;
	planId: string;
	step?: string;
	embedded?: boolean;
}) {
	const path = { workspaceSlug, planId };
	const { workspaces } = useActiveWorkspaceSlug();
	const workspaceName = workspaces.find(
		({ workspaceSlug: slug }) => slug === workspaceSlug,
	)?.displayName;
	const [moving, setMoving] = useState<string>();
	const client = useQueryClient();
	const options = getOwnMentoringPlanOptions({ path });
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const plan = query.isError ? undefined : query.data;
	const markSeen = useMutation(markOwnPlanSeenMutation()).mutateAsync;
	useEffect(() => {
		if (plan?.homeNew === true) {
			void markSeen({ path: { workspaceSlug, planId, version: plan.publishedVersion } })
				.then(async () => client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() }))
				.catch(() => undefined);
		}
	}, [client, markSeen, workspaceSlug, planId, plan?.homeNew, plan?.publishedVersion]);

	const refresh = async (changed: OwnMentoringPlan) => {
		await client.cancelQueries({ queryKey: options.queryKey });
		client.setQueryData(options.queryKey, changed);
		void client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
	};
	const scope = { id: `personal-plan:${workspaceSlug}:${planId}` };
	const done = useMutation({
		...completeOwnMilestoneMutation(),
		scope,
		onSuccess: refresh,
		onError,
	});
	const undo = useMutation({
		...undoOwnMilestoneCompletionMutation(),
		scope,
		onSuccess: refresh,
		onError,
	});
	const change = useMutation({
		...setOwnMilestoneMutation(),
		scope,
		onSuccess: async (changed) => {
			setMoving(undefined);
			await refresh(changed);
		},
		onError,
	});
	const leave = useMutation({
		...leaveMentoringPlanContactMutation(),
		onSuccess: async () => {
			await query.refetch();
			void client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
		},
		onError,
	});
	const steps = plan === undefined ? [] : milestonesOf(plan);
	const active = steps.find(({ milestone }) => moving === milestone) ?? null;
	const pendingChanges: OwnMilestoneChange[] = [];
	if (done.isPending) {
		const { milestone } = done.variables.path;
		pendingChanges.push({
			planId,
			milestone,
			status: "DONE",
			daysLater: steps.find((own) => own.milestone === milestone)?.daysLater ?? 0,
		});
	}
	if (undo.isPending) {
		const { milestone } = undo.variables.path;
		pendingChanges.push({
			planId,
			milestone,
			status: "OPEN",
			daysLater: steps.find((own) => own.milestone === milestone)?.daysLater ?? 0,
		});
	}
	if (change.isPending) {
		pendingChanges.push({
			planId,
			milestone: change.variables.path.milestone,
			...change.variables.body,
		});
	}

	const state = panelState(query, (data): OwnMentoringPlansReady & { status: "ready" } => ({
		status: "ready",
		plans: [data],
		pendingChanges,
		pendingContactPlan: leave.isPending ? planId : undefined,
		onChange: ({ milestone, status, daysLater }) => {
			const target = { ...path, milestone };
			const own = steps.find((candidate) => candidate.milestone === milestone);
			if (status === "DONE") {
				done.mutate({ path: target });
			} else if (own?.status === "DONE" && own.doneAt != null) {
				undo.mutate({ path: target, query: { doneAt: own.doneAt } });
			} else {
				change.mutate({ path: target, body: { status, daysLater } });
			}
		},
		onMove: (_id, milestone) => {
			change.reset();
			setMoving(milestone);
		},
		onLeaveContact: () => leave.mutate({ path }),
	}));

	let section = null;
	if (state.status === "ready") {
		section = <OwnMentoringPlanSections {...state} headingId="plan-title" embedded step={step} />;
	} else if (state.status === "error" && problemStatusOf(state.error) !== 404) {
		section = (
			<QueryErrorAlert
				title="We could not load your part of the plan"
				error={state.error}
				{...readRetry(query)}
			/>
		);
	}

	return (
		<>
			{embedded ? (
				section
			) : (
				<OwnMentoringPlansPage
					state={state}
					step={step}
					workspaceName={workspaceName}
					detail
					back={<PageBackLink render={<Link to="/home/plans" />}>All plans</PageBackLink>}
				/>
			)}
			<MoveMilestoneDialog
				milestone={active}
				pending={change.isPending}
				error={change.error}
				onSave={(daysLater) => {
					if (active !== null) {
						change.mutate({
							path: { ...path, milestone: active.milestone },
							body: { status: "OPEN", daysLater },
						});
					}
				}}
				onClose={() => setMoving(undefined)}
			/>
		</>
	);
}
