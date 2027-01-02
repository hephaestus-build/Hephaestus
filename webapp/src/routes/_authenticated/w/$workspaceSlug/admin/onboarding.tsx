import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { combineReadFailures } from "@/lib/panel-state";

import {
	getMemberOnboardingLinkOptionsOptions,
	getMemberOnboardingOptions,
	getMemberOnboardingSettingsOptions,
	getMemberOnboardingSettingsQueryKey,
	updateMemberOnboardingSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	type SettingsSubmission,
	type WorkspaceOnboardingSettingsPageProps,
	WorkspaceOnboardingSettingsPage,
} from "@/areas/organizations/membership/admin/onboarding/WorkspaceOnboardingSettingsPage";
import { setupLinks } from "@/domain/items/setup-links";
import { hasMinimumWorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { problemDetailOf } from "@/lib/problem-detail";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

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
	const path = { workspaceSlug };
	const queryClient = useQueryClient();
	const settings = useQuery(getMemberOnboardingSettingsOptions({ path }));
	const links = useQuery(getMemberOnboardingLinkOptionsOptions({ path }));
	const save = useMutation({
		...updateMemberOnboardingSettingsMutation(),
		onSuccess: (data, variables) => {
			const savedPath = variables.path;
			queryClient.setQueryData(getMemberOnboardingSettingsQueryKey({ path: savedPath }), data);
			void queryClient.invalidateQueries(getMemberOnboardingOptions({ path: savedPath }));
			void queryClient.invalidateQueries(
				getMemberOnboardingLinkOptionsOptions({ path: savedPath }),
			);
		},
	});
	let submission: SettingsSubmission = { status: "idle" };
	if (save.isPending) {
		submission = { status: "saving" };
	} else if (save.isError) {
		submission = { status: "error", message: problemDetailOf(save.error) };
	}
	let state: WorkspaceOnboardingSettingsPageProps["state"];
	const failure = combineReadFailures([settings, links]);
	if (failure !== undefined) {
		state = failure;
	} else if (settings.data === undefined || links.data === undefined) {
		state = { status: "loading" };
	} else {
		state = {
			status: "ready",
			settings: settings.data,
			links: setupLinks(links.data),
			submission,
			onSave: async (body) => save.mutateAsync({ path, body }),
		};
	}
	return <WorkspaceOnboardingSettingsPage workspaceSlug={workspaceSlug} state={state} />;
}
