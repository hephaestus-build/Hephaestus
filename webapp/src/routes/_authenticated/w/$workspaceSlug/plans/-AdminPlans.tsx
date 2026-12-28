import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";

import {
	createMentoringPlanMutation,
	getMentoringPlanQueryKey,
	listMentoringPlansOptions,
	listMentoringPlansQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { MentoringPlansPage } from "@/areas/mentor/admin/plans/MentoringPlansPage";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** A browser can report a zone that the page does not offer, such as an old name of one. */
function startingTimeZone(): string {
	const zone = browserTimeZone();
	return TIME_ZONES.includes(zone) ? zone : "UTC";
}

export function AdminPlans({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const navigate = useNavigate();
	const queryClient = useQueryClient();
	const plans = useQuery(listMentoringPlansOptions({ path }));
	const create = useMutation({
		...createMentoringPlanMutation(),
		onSuccess: async (plan) => {
			queryClient.setQueryData(
				getMentoringPlanQueryKey({ path: { workspaceSlug, planId: plan.id } }),
				plan,
			);
			void queryClient.invalidateQueries({ queryKey: listMentoringPlansQueryKey({ path }) });
			await navigate({
				to: "/w/$workspaceSlug/plans/$planId",
				params: { workspaceSlug, planId: plan.id },
			});
		},
		onError: (error) =>
			toast.error("We could not create the plan", { description: problemDetailOf(error) }),
	});
	return (
		<MentoringPlansPage
			workspaceSlug={workspaceSlug}
			state={panelState(plans, (data) => ({ status: "ready" as const, plans: data }))}
			creating={create.isPending}
			onCreate={(name) =>
				create.mutate({
					path,
					body: {
						draft: { name, timeZone: startingTimeZone(), milestones: [], moments: [] },
					},
				})
			}
		/>
	);
}
