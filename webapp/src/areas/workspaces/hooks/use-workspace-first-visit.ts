import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { combineReadFailures } from "@/lib/panel-state";

import {
	getMemberOnboardingLinkOptionsOptions,
	getMemberOnboardingOptions,
	getMemberOnboardingSettingsOptions,
	getMemberOnboardingSettingsQueryKey,
	updateMemberOnboardingSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	SettingsSubmission,
	WorkspaceOnboardingSettingsPageProps,
} from "@/areas/workspaces/admin/onboarding/WorkspaceOnboardingSettingsPage";
import { problemDetailOf } from "@/lib/problem-detail";

export function useWorkspaceFirstVisit(workspaceSlug: string, canEdit: boolean) {
	const path = { workspaceSlug };
	const queryClient = useQueryClient();
	const settings = useQuery(getMemberOnboardingSettingsOptions({ path }));
	const links = useQuery({ ...getMemberOnboardingLinkOptionsOptions({ path }), enabled: canEdit });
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
	const failure = combineReadFailures(canEdit ? [settings, links] : [settings]);
	if (failure !== undefined) {
		state = failure;
	} else if (settings.data === undefined || (canEdit && links.data === undefined)) {
		state = { status: "loading" };
	} else if (links.data === undefined || !canEdit) {
		state = { status: "read-only", settings: settings.data };
	} else {
		state = {
			status: "ready",
			settings: settings.data,
			links: links.data,
			submission,
			onSave: async (body) => save.mutateAsync({ path, body }),
		};
	}
	return state;
}
