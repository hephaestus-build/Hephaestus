import { createFileRoute, redirect } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { resolveWorkspaceMembership } from "@/app/access/workspace-gate";
import { useMemberOnboardingSettings } from "@/modules/organizations/membership/onboarding/use-member-onboarding-settings";
import { WorkspaceOnboardingSettingsPage } from "@/modules/organizations/membership/onboarding/WorkspaceOnboardingSettingsPage";
import { hasMinimumWorkspaceRole } from "@/modules/organizations/workspaces/shared/workspace-roles";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/onboarding")({
	head: workspaceAdminHead(PAGE_LABELS["member-onboarding"]),
	remountDeps: ({ params }) => params.workspaceSlug,
	beforeLoad: async ({ context, params }) => {
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "OWNER")) {
			throw redirect({ to: "/w/$workspaceSlug/admin/settings", params, replace: true });
		}
	},
	component: OnboardingSettingsRoute,
});

function OnboardingSettingsRoute() {
	const { workspaceSlug } = Route.useParams();
	const state = useMemberOnboardingSettings(workspaceSlug);
	return <WorkspaceOnboardingSettingsPage workspaceSlug={workspaceSlug} state={state} />;
}
