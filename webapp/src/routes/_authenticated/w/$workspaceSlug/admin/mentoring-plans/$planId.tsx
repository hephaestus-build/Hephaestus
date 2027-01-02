import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { lazy, useState } from "react";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import {
	deleteMentoringPlanMutation,
	getMentoringPlanOptions,
	getMentoringPlanQueryKey,
	getMentoringPlanVersionOptions,
	listMentoringPlansQueryKey,
	listMentoringPlanVersionsOptions,
	listMentoringPlanVersionsQueryKey,
	removeMentoringPlanContactMutation,
	saveMentoringPlanDraftMutation,
	setMentoringPlanAudienceMutation,
	setMentoringPlanContactMutation,
	setMentoringPlanStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import type { MentoringPlan } from "@/api/types.gen";
import {
	MentoringPlanPage,
	type MentoringPlanPageProps,
	type PlanWrite,
} from "@/areas/mentoring/plans/admin/MentoringPlanPage";
import { PlanVersionDialog } from "@/areas/mentoring/plans/admin/PlanVersionDialog";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

import { usePlanMembers, usePlanPreview } from "./-plan-reads";

const PlanAudienceDialog = lazy(async () => {
	const { PlanAudienceDialog: Dialog } =
		await import("@/areas/mentoring/plans/admin/PlanAudienceDialog");
	return { default: Dialog };
});
const PlanContactDialog = lazy(async () => {
	const { PlanContactDialog: Dialog } =
		await import("@/areas/mentoring/plans/admin/PlanContactDialog");
	return { default: Dialog };
});

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/$planId",
)({
	head: workspaceAdminHead("Mentoring plan"),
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
	/** The open dialog, with the revision that it shows, so a later change by somebody else is refused. */
	const [choosing, setChoosing] = useState<{ what: "people" | "contact"; revision: number } | null>(
		null,
	);
	const [version, setVersion] = useState<number | null>(null);

	const read = useQuery(getMentoringPlanOptions({ path }));
	// A failed read in the background keeps the plan, and with it what the admin typed. A plan that is gone goes.
	const plan = problemStatusOf(read.error) === 404 ? undefined : read.data;
	const preview = usePlanPreview(path, plan, read);
	const versions = useQuery(listMentoringPlanVersionsOptions({ path }));
	const versionRead = useQuery({
		...getMentoringPlanVersionOptions({ path: { ...path, number: version ?? 0 } }),
		enabled: version !== null,
	});
	const members = usePlanMembers(workspaceSlug, choosing !== null);

	const listKey = listMentoringPlansQueryKey({ path: { workspaceSlug } });
	const planKey = getMentoringPlanQueryKey({ path });
	const write = {
		onSuccess: async (changed: MentoringPlan) => {
			// A read that started before this answer would put the old plan back.
			await queryClient.cancelQueries({ queryKey: planKey });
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
	/** A write from a dialog, which stays open until the server took it. */
	const dialogWrite = (saved: string) => ({
		onSuccess: async (changed: MentoringPlan) => {
			await write.onSuccess(changed);
			setChoosing(null);
			toast.success(saved);
		},
		onError: async (error: unknown) => {
			await write.onError(error);
			if (planHadChanged(error)) {
				const now = queryClient.getQueryData<MentoringPlan>(planKey);
				setChoosing((open) => (open && now ? { ...open, revision: now.revision } : null));
			}
		},
	});
	const setAudience = useMutation({
		...setMentoringPlanAudienceMutation(),
		...dialogWrite("People saved"),
	});
	const setContact = useMutation({
		...setMentoringPlanContactMutation(),
		...dialogWrite("Person to ask saved"),
	});
	const removeContact = useMutation({
		...removeMentoringPlanContactMutation(),
		...dialogWrite("The plan names nobody to ask now"),
	});
	const contactError = setContact.error ?? removeContact.error;
	const setStatus = useMutation({
		...setMentoringPlanStatusMutation(),
		onSuccess: async (changed, { body }) => {
			await write.onSuccess(changed);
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
					onDiscard: () => save.reset(),
					onPublish: () =>
						setStatus.mutate({ path, body: { revision: plan.revision, status: "PUBLISHED" } }),
					onWithdraw: () =>
						setStatus.mutate({ path, body: { revision: plan.revision, status: "WITHDRAWN" } }),
					onDelete: async (revision) => remove.mutateAsync({ path, query: { revision } }),
					onChangeAudience: () => {
						setAudience.reset();
						setChoosing({ what: "people", revision: plan.revision });
					},
					onChangeContact: () => {
						setContact.reset();
						removeContact.reset();
						setChoosing({ what: "contact", revision: plan.revision });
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
							name: PAGE_LABELS["mentoring-plans"],
						}}
					/>
				}
				state={state}
			/>
			<LoadOnOpen open={choosing?.what === "people"}>
				<PlanAudienceDialog
					plan={choosing?.what === "people" && plan !== undefined ? plan : null}
					members={members}
					pending={setAudience.isPending}
					changedElsewhere={planHadChanged(setAudience.error)}
					error={planHadChanged(setAudience.error) ? undefined : setAudience.error}
					onSave={(audience, accountIds) => {
						if (choosing !== null) {
							setAudience.mutate({
								path,
								body: { revision: choosing.revision, audience, accountIds },
							});
						}
					}}
					onClose={() => setChoosing(null)}
				/>
			</LoadOnOpen>
			<LoadOnOpen open={choosing?.what === "contact"}>
				<PlanContactDialog
					plan={choosing?.what === "contact" && plan !== undefined ? plan : null}
					members={members}
					pending={setContact.isPending || removeContact.isPending}
					changedElsewhere={planHadChanged(contactError)}
					error={planHadChanged(contactError) ? undefined : contactError}
					onSave={(accountId) => {
						if (choosing === null) {
							return;
						}
						const { revision } = choosing;
						// Only the last try counts, whichever of the two it was.
						setContact.reset();
						removeContact.reset();
						if (accountId === null) {
							removeContact.mutate({ path, query: { revision } });
						} else {
							setContact.mutate({ path, body: { revision, accountId } });
						}
					}}
					onClose={() => setChoosing(null)}
				/>
			</LoadOnOpen>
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
