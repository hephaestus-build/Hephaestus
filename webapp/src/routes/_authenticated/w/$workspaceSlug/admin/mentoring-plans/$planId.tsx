import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useState } from "react";

import {
	deleteMentoringPlanMutation,
	getMentoringPlanOptions,
	getMentoringPlanQueryKey,
	getMentoringPlanVersionOptions,
	listMentoringPlansQueryKey,
	listMentoringPlanVersionsOptions,
	listMentoringPlanVersionsQueryKey,
	saveMentoringPlanDraftMutation,
	setMentoringPlanAudienceMutation,
	setMentoringPlanStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import type { MentoringPlan } from "@/api/types.gen";
import {
	MentoringPlanPage,
	type MentoringPlanPageProps,
	type PlanWrite,
} from "@/areas/mentor/admin/plans/MentoringPlanPage";
import { PlanAudienceDialog } from "@/areas/mentor/admin/plans/PlanAudienceDialog";
import { PlanVersionDialog } from "@/areas/mentor/admin/plans/PlanVersionDialog";
import { panelState } from "@/components/common/panel-state";
import { PageBack } from "@/components/layout/PageBack";
import { workspaceAdminHead } from "@/lib/page-title";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { usePlanMembers, usePlanPreview } from "./-plan-reads";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/$planId",
)({
	head: workspaceAdminHead("Mentoring Plan"),
	remountDeps: ({ params }) => params,
	component: MentoringPlanRoute,
});

/** The server refuses a change of a plan that changed since this page read it. */
const planHadChanged = (error: unknown) => problemStatusOf(error) === 409;

function MentoringPlanRoute() {
	const { workspaceSlug, planId } = Route.useParams();
	const path = { workspaceSlug, planId };
	const navigate = useNavigate();
	const queryClient = useQueryClient();
	const [choosingPeople, setChoosingPeople] = useState(false);
	const [version, setVersion] = useState<number | null>(null);

	const read = useQuery(getMentoringPlanOptions({ path }));
	// A failed read in the background keeps the plan, and with it what the admin typed. A plan that is gone goes.
	const plan = problemStatusOf(read.error) === 404 ? undefined : read.data;
	const preview = usePlanPreview(path, plan);
	const versions = useQuery(listMentoringPlanVersionsOptions({ path }));
	const versionRead = useQuery({
		...getMentoringPlanVersionOptions({ path: { ...path, number: version ?? 0 } }),
		enabled: version !== null,
	});
	const members = usePlanMembers(workspaceSlug, choosingPeople);

	const listKey = listMentoringPlansQueryKey({ path: { workspaceSlug } });
	const planKey = getMentoringPlanQueryKey({ path });
	const write = {
		onSuccess: (changed: MentoringPlan) => {
			queryClient.setQueryData(planKey, changed);
			void queryClient.invalidateQueries({ queryKey: listKey });
		},
		// The page shows the plan as it is now before it says that the change was refused.
		onError: async (error: unknown) => {
			if (planHadChanged(error)) {
				await queryClient.invalidateQueries({ queryKey: planKey });
			}
		},
	};
	/** Reports a refused change that has no form to show it in. */
	const reportRefusal = async (title: string, error: unknown) => {
		await write.onError(error);
		if (planHadChanged(error)) {
			toast.warning(title, {
				description:
					"Somebody changed the plan since you opened it. The page shows it as it is now. Check it, then try again.",
			});
		} else {
			toast.error(title, { description: problemDetailOf(error) });
		}
	};

	const save = useMutation({ ...saveMentoringPlanDraftMutation(), ...write });
	const setAudience = useMutation({
		...setMentoringPlanAudienceMutation(),
		...write,
		onSuccess: (changed) => {
			write.onSuccess(changed);
			setChoosingPeople(false);
			toast.success("People saved");
		},
	});
	const setStatus = useMutation({
		...setMentoringPlanStatusMutation(),
		onSuccess: (changed, { body }) => {
			write.onSuccess(changed);
			void queryClient.invalidateQueries({
				queryKey: listMentoringPlanVersionsQueryKey({ path }),
			});
			toast.success(body.status === "PUBLISHED" ? "Plan published" : "Plan withdrawn");
		},
		onError: async (error, { body }) =>
			reportRefusal(
				body.status === "PUBLISHED"
					? "We could not publish the plan"
					: "We could not withdraw the plan",
				error,
			),
	});
	const remove = useMutation({
		...deleteMentoringPlanMutation(),
		onSuccess: async () => {
			void queryClient.invalidateQueries({ queryKey: listKey });
			await navigate({ to: "/w/$workspaceSlug/admin/mentoring-plans", params: { workspaceSlug } });
			queryClient.removeQueries({ queryKey: planKey });
			toast.success("Plan deleted");
		},
		onError: async (error) => reportRefusal("We could not delete the plan", error),
	});

	let pendingWrite: PlanWrite | undefined;
	if (save.isPending) {
		pendingWrite = "save";
	} else if (setStatus.isPending) {
		pendingWrite = setStatus.variables.body.status === "PUBLISHED" ? "publish" : "withdraw";
	} else if (remove.isPending) {
		pendingWrite = "delete";
	}

	const state: MentoringPlanPageProps["state"] =
		plan === undefined
			? panelState(read, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					plan,
					preview,
					versions: panelState(versions, (data) => ({
						status: "ready" as const,
						versions: data,
					})),
					pendingWrite,
					saveWasStale: planHadChanged(save.error),
					saveError: planHadChanged(save.error) ? undefined : save.error,
					onSave: (draft) => save.mutate({ path, body: { revision: plan.revision, draft } }),
					onPublish: () =>
						setStatus.mutate({ path, body: { revision: plan.revision, status: "PUBLISHED" } }),
					onWithdraw: () =>
						setStatus.mutate({ path, body: { revision: plan.revision, status: "WITHDRAWN" } }),
					onDelete: async () => remove.mutateAsync({ path, query: { revision: plan.revision } }),
					onChangeAudience: () => {
						setAudience.reset();
						setChoosingPeople(true);
					},
					onReadVersion: setVersion,
				};

	return (
		<>
			<MentoringPlanPage
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/admin/mentoring-plans`,
							name: "Mentoring Plans",
						}}
					/>
				}
				state={state}
			/>
			<PlanAudienceDialog
				plan={choosingPeople && plan !== undefined ? plan : null}
				members={members}
				pending={setAudience.isPending}
				changedElsewhere={planHadChanged(setAudience.error)}
				error={planHadChanged(setAudience.error) ? undefined : setAudience.error}
				onSave={(audience, accountIds) => {
					if (plan !== undefined) {
						setAudience.mutate({
							path,
							body: { revision: plan.revision, audience, accountIds },
						});
					}
				}}
				onClose={() => setChoosingPeople(false)}
			/>
			<PlanVersionDialog
				version={version}
				state={panelState(versionRead, ({ plan: published }) => ({
					status: "ready" as const,
					plan: published,
				}))}
				onClose={() => setVersion(null)}
			/>
		</>
	);
}
