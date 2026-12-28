import { useQuery } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";

import {
	getMemberOnboardingOptions,
	getWorkspaceOverviewOptions,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceOverviewPage } from "@/areas/workspaces/admin/overview/WorkspaceOverviewPage";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { problemIsRetryable } from "@/lib/problem-detail";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/overview")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	head: () => ({ meta: [{ title: `${PAGE_LABELS["workspace-overview"]} · Hephaestus` }] }),
	beforeLoad: async ({ context, params }) => {
		if (context.administrationWorkspace !== undefined) {
			return { overviewMember: false };
		}
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({ to: "/w/$workspaceSlug", params, replace: true });
		}
		return { overviewMember: true };
	},
	component: OverviewRoute,
});

function OverviewRoute() {
	const { workspaceSlug } = Route.useParams();
	const { overviewMember } = Route.useRouteContext();
	const path = { workspaceSlug };
	const options = getWorkspaceOverviewOptions({ path });
	const query = useQuery({ ...options, refetchInterval: BACKGROUND_POLL_MS });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const onboarding = useQuery({ ...getMemberOnboardingOptions({ path }), enabled: overviewMember });
	const { hide } = useGetStartedHidden(workspaceSlug);

	return (
		<WorkspaceOverviewPage
			workspaceSlug={workspaceSlug}
			member={overviewMember}
			state={
				query.data !== undefined && (!query.isError || problemIsRetryable(query.error))
					? { status: "ready", overview: query.data, refreshFailed: query.isError }
					: query.isError
						? { status: "error", error: query.error }
						: { status: "loading" }
			}
			onRetry={() => void query.refetch()}
			retrying={query.isRefetching}
			setupHidden={onboarding.data?.getStartedHidden}
			onHideSetup={overviewMember ? hide : undefined}
		/>
	);
}
