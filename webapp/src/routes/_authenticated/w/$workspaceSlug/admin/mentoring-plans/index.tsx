import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	createMentoringPlanMutation,
	getMentoringPlanQueryKey,
	listMentoringPlansOptions,
	listMentoringPlansQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { MentoringPlansPage } from "@/areas/mentor/admin/plans/MentoringPlansPage";
import { ReviewTabs } from "@/areas/reviews/admin/practice-reviews/ReviewTabs";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/mentoring-plans/")({
	head: workspaceAdminHead(PAGE_LABELS["mentoring-plans"]),
	component: MentoringPlansRoute,
});

/** A browser can report a zone that the page does not offer, such as an old name of one. */
function startingTimeZone(): string {
	const zone = browserTimeZone();
	return TIME_ZONES.includes(zone) ? zone : "UTC";
}

function MentoringPlansRoute() {
	const { workspaceSlug } = Route.useParams();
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
				to: "/w/$workspaceSlug/admin/mentoring-plans/$planId",
				params: { workspaceSlug, planId: plan.id },
			});
		},
		onError: (error) =>
			toast.error("Couldn’t create the plan", { description: problemDetailOf(error) }),
	});
	return (
		<MentoringPlansPage
			tabs={<ReviewTabs workspaceSlug={workspaceSlug} entry="sent-feedback" />}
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
