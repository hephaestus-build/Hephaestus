import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getMemberOnboardingLinkOptionsOptions,
	updateMemberOnboardingSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import { combineReadFailures } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import {
	memberSetupOptions,
	memberSetupSettingsOptions,
} from "@/modules/organizations/membership/member-setup-cache";
import type {
	SettingsSubmission,
	WorkspaceOnboardingSettingsPageProps,
} from "@/modules/organizations/membership/onboarding/WorkspaceOnboardingSettingsPage";
import { setupLinks } from "@/modules/organizations/membership/setup-links";

/** What the workspace asks of a new member, as the state of `WorkspaceOnboardingSettingsPage`. */
export function useMemberOnboardingSettings(
	workspaceSlug: string,
): WorkspaceOnboardingSettingsPageProps["state"] {
	const path = { workspaceSlug };
	const queryClient = useQueryClient();
	const settings = useQuery(memberSetupSettingsOptions(workspaceSlug));
	const links = useQuery(getMemberOnboardingLinkOptionsOptions({ path }));
	const save = useMutation({
		...updateMemberOnboardingSettingsMutation(),
		onSuccess: (data, variables) => {
			const savedPath = variables.path;
			queryClient.setQueryData(memberSetupSettingsOptions(savedPath.workspaceSlug).queryKey, data);
			void queryClient.invalidateQueries(memberSetupOptions(savedPath.workspaceSlug));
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
	const failure = combineReadFailures([settings, links]);
	if (failure !== undefined) {
		return failure;
	}
	if (settings.data === undefined || links.data === undefined) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		settings: settings.data,
		links: setupLinks(links.data),
		submission,
		onSave: async (body) => save.mutateAsync({ path, body }),
	};
}
