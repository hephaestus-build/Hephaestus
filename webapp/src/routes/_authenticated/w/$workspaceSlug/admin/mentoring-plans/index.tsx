import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";

import {
	createMentoringPlanMutation,
	getMentoringPlanQueryKey,
	listMentoringPlansOptions,
	listMentoringPlansQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { MentoringPlansPage } from "@/areas/mentoring/plans/admin/MentoringPlansPage";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { entryLabel, PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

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
	const { chromeWorkspace } = useWorkspaceAccess();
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
			toast.error("We could not create the plan", { description: problemDetailOf(error) }),
	});
	return (
		<MentoringPlansPage
			back={
				// Someone who administers the workspace without being a member has no plans of their own.
				chromeWorkspace !== undefined && (
					<PageBackLink
						render={<Link to="/w/$workspaceSlug/mentoring-plans" params={{ workspaceSlug }} />}
					>
						{`Back to ${entryLabel("your-mentoring-plans")}`}
					</PageBackLink>
				)
			}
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
