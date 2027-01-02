import { createFileRoute, retainSearchParams } from "@tanstack/react-router";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import type { StepUpRequest } from "@/lib/problem-detail";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { GoalsContainer } from "@/modules/plans/goals/GoalsContainer";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { ProfileSettingsContainer } from "@/modules/profile/preferences/ProfileSettingsContainer";
import type { Route as RootRoute } from "@/routes/__root";

export const Route = createFileRoute("/_authenticated/our-work")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead(PAGE_LABELS["personal-goal"]),
	component: GoalsPage,
});

const confirmAccess = (request: StepUpRequest) => <RecentSignInContainer {...request} />;

function GoalsPage() {
	const { chromeWorkspace, isLoading } = useActiveWorkspaceSlug();
	return (
		<PageLayout>
			<PageHeader title="Goals and preferences" />
			<div className="max-w-3xl space-y-8">
				<GoalsContainer
					workspace={
						chromeWorkspace && {
							slug: chromeWorkspace.workspaceSlug,
							name: chromeWorkspace.displayName,
						}
					}
					workspaceLoading={isLoading}
					confirmAccess={confirmAccess}
				/>
				<ProfileSettingsContainer confirmAccess={confirmAccess} />
			</div>
		</PageLayout>
	);
}
