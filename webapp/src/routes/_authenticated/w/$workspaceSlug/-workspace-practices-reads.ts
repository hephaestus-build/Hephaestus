import { useQuery } from "@tanstack/react-query";

import {
	getAdminPracticePageOptions,
	getPracticeDefinitionOptionsOptions,
	getFeedbackModeRollupOptions,
	getMemberPracticePageOptions,
	getPracticePageFilesOptions,
	getPracticeTrialOptions,
	getPracticeWorkflowOptions,
	getPracticeWorkspaceOverviewOptions,
	listMemberPracticesOptions,
	listPracticeTestsOptions,
	listAdminPracticePagesOptions,
	listPracticeGroupsOptions,
	listPracticeReleasesOptions,
	listPracticeVersionsOptions,
} from "@/api/@tanstack/react-query.gen";
import { isProblemType } from "@/lib/problem-detail";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const WORKSPACE_STALE_MS = 5 * 60 * 1000;

export const overviewRead = (workspaceSlug: string) => ({
	...getPracticeWorkspaceOverviewOptions({ path: { workspaceSlug } }),
	staleTime: WORKSPACE_STALE_MS,
});

export function usePracticeListReads(workspaceSlug: string, isAdmin: boolean) {
	const path = { workspaceSlug };
	const adminOptions = listAdminPracticePagesOptions({ path, ...inlinePasskey });
	const admin = useQuery({ ...adminOptions, enabled: isAdmin });
	const members = useQuery({
		...listMemberPracticesOptions({ path }),
		enabled: !isAdmin || (admin.isError && isProblemType(admin.error, "passkey-required")),
	});
	const groups = useQuery({
		...listPracticeGroupsOptions({ path, ...inlinePasskey }),
		enabled: isAdmin,
	});
	const releases = useQuery({
		...listPracticeReleasesOptions({ path, ...inlinePasskey }),
		enabled: isAdmin,
	});
	const standings = useQuery(overviewRead(workspaceSlug));
	useQueryReadRefusal(adminOptions.queryKey, admin.isError, admin.error);
	return { members, admin, groups, releases, standings };
}

export function usePracticePageReads(
	workspaceSlug: string,
	practiceId: string,
	isAdmin: boolean,
	tab: string,
	testPage: number,
	trialId: string | undefined,
) {
	const path = { workspaceSlug, practiceId };
	const member = useQuery(getMemberPracticePageOptions({ path }));
	const adminOptions = getAdminPracticePageOptions({ path, ...inlinePasskey });
	const admin = useQuery({ ...adminOptions, enabled: isAdmin });
	useQueryReadRefusal(adminOptions.queryKey, admin.isError, admin.error);
	const practiceSlug = isAdmin && !admin.isError ? admin.data?.slug : undefined;
	const practicePath = { workspaceSlug, practiceSlug: practiceSlug ?? "" };
	const workflow = useQuery({
		...getPracticeWorkflowOptions({ path: practicePath, ...inlinePasskey }),
		enabled: practiceSlug !== undefined,
	});
	const versions = useQuery({
		...listPracticeVersionsOptions({ path: practicePath, ...inlinePasskey }),
		enabled: practiceSlug !== undefined && (tab === "versions" || tab === "tests"),
	});
	const standings = useQuery({
		...overviewRead(workspaceSlug),
		enabled: !member.isError && member.data !== undefined,
	});
	const feedbackMode = useQuery({
		...getFeedbackModeRollupOptions({ path: { workspaceSlug }, ...inlinePasskey }),
		enabled: isAdmin,
	});
	const files = useQuery({ ...getPracticePageFilesOptions({ path, ...inlinePasskey }), enabled: practiceSlug !== undefined && tab === "workflow" });
	const tests = useQuery({ ...listPracticeTestsOptions({ path: { workspaceSlug }, query: { practiceId: Number(practiceId), page: testPage }, ...inlinePasskey }), enabled: practiceSlug !== undefined && tab === "tests" });
	const trial = useQuery({ ...getPracticeTrialOptions({ path: { workspaceSlug, trialId: trialId ?? "" }, ...inlinePasskey }), enabled: practiceSlug !== undefined && tab === "tests" && trialId !== undefined });
	return { member, admin, workflow, versions, standings, feedbackMode, files, tests, trial };
}


export function usePracticeEditorReads(workspaceSlug: string, enabled: boolean) {
	const path = { workspaceSlug };
	const definition = useQuery({ ...getPracticeDefinitionOptionsOptions({ path, ...inlinePasskey }), enabled });
	const groups = useQuery({ ...listPracticeGroupsOptions({ path, ...inlinePasskey }), enabled });
	return { definition, groups };
}
