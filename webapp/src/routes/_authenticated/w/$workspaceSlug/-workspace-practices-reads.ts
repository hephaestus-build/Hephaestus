import { useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getAdminPracticePageOptions,
	getPracticeDefinitionOptionsOptions,
	getFeedbackModeRollupOptions,
	getFeedbackSettingsOptions,
	getMemberPracticePageOptions,
	getOwnResultOptions,
	getOwnPracticeStandingsOptions,
	getPracticePageFilesOptions,
	getPracticeTrialOptions,
	getPracticeWorkflowOptions,
	getPracticeWorkspaceOverviewOptions,
	getPracticeWorkspaceTilesOptions,
	getReviewOverviewOptions,
	getPracticeActivityOptions,
	listMemberPracticesOptions,
	listPracticeTestsOptions,
	listOwnResultsInfiniteOptions,
	listAdminPracticePagesOptions,
	listPracticeGroupsOptions,
	listPracticeProposalsOptions,
	listPracticeReleasesOptions,
	listPracticeVersionsOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	ALL_TIME,
	reviewRangeStart,
	UTC_DAY_MS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import type { AcrossWorkspaceWindow } from "@/areas/reviews/practices-across-the-workspace/across-workspace-copy";
import { useNow } from "@/hooks/use-now";
import { isProblemType } from "@/lib/problem-detail";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const WORKSPACE_STALE_MS = 5 * 60 * 1000;

export const overviewRead = (workspaceSlug: string) => ({
	...getPracticeWorkspaceOverviewOptions({ path: { workspaceSlug } }),
	staleTime: WORKSPACE_STALE_MS,
});

export const figuresRead = (workspaceSlug: string, window: AcrossWorkspaceWindow) => ({
	...getPracticeWorkspaceTilesOptions({ path: { workspaceSlug }, query: { window } }),
	staleTime: WORKSPACE_STALE_MS,
});

export function usePracticeListReads(workspaceSlug: string, isAdmin: boolean, canReadOwn: boolean) {
	const path = { workspaceSlug };
	const adminOptions = listAdminPracticePagesOptions({ path, ...inlinePasskey });
	const admin = useQuery({ ...adminOptions, enabled: isAdmin });
	const members = useQuery({
		...listMemberPracticesOptions({ path }),
		enabled:
			canReadOwn && (!isAdmin || (admin.isError && isProblemType(admin.error, "passkey-required"))),
	});
	const groups = useQuery({
		...listPracticeGroupsOptions({ path, ...inlinePasskey }),
		enabled: isAdmin,
	});
	const releases = useQuery({
		...listPracticeReleasesOptions({ path, ...inlinePasskey }),
		enabled: isAdmin,
	});
	const standings = useQuery({ ...overviewRead(workspaceSlug), enabled: canReadOwn });
	const proposals = useQuery({
		...listPracticeProposalsOptions({ path, ...inlinePasskey }),
		enabled: isAdmin,
	});
	useQueryReadRefusal(adminOptions.queryKey, admin.isError, admin.error);
	return { members, admin, groups, releases, proposals, standings };
}

export function usePracticePageReads(
	workspaceSlug: string,
	practiceId: string,
	isAdmin: boolean,
	canReadOwn: boolean,
	tab: string,
	testPage: number,
	trialId: string | undefined,
	selectedVersion?: string,
) {
	const path = { workspaceSlug, practiceId };
	const member = useQuery({ ...getMemberPracticePageOptions({ path }), enabled: canReadOwn });
	const adminOptions = getAdminPracticePageOptions({ path, ...inlinePasskey });
	const admin = useQuery({ ...adminOptions, enabled: isAdmin });
	useQueryReadRefusal(adminOptions.queryKey, admin.isError, admin.error);
	const practiceSlug = isAdmin && !admin.isError ? admin.data?.slug : undefined;
	const practicePath = { workspaceSlug, practiceSlug: practiceSlug ?? "" };
	const workflow = useQuery({
		...getPracticeWorkflowOptions({
			path: practicePath,
			query:
				tab === "versions" && selectedVersion !== undefined
					? { versionId: selectedVersion }
					: undefined,
			...inlinePasskey,
		}),
		enabled: practiceSlug !== undefined,
	});
	const versions = useQuery({
		...listPracticeVersionsOptions({ path: practicePath, ...inlinePasskey }),
		enabled:
			practiceSlug !== undefined &&
			admin.data?.state !== "DRAFT" &&
			(tab === "versions" || tab === "tests"),
	});
	const standings = useQuery({
		...overviewRead(workspaceSlug),
		enabled: canReadOwn && !member.isError && member.data !== undefined,
	});
	const feedbackMode = useQuery({
		...getFeedbackModeRollupOptions({ path: { workspaceSlug }, ...inlinePasskey }),
		enabled: isAdmin,
	});
	const guideOptions = useQuery({
		...getPracticeDefinitionOptionsOptions({ path: { workspaceSlug }, ...inlinePasskey }),
		enabled: practiceSlug !== undefined && tab === "guide",
	});
	const settings = useQuery({
		...getFeedbackSettingsOptions({ path: { workspaceSlug }, ...inlinePasskey }),
		enabled: practiceSlug !== undefined,
	});

	const files = useQuery({
		...getPracticePageFilesOptions({ path, ...inlinePasskey }),
		enabled: practiceSlug !== undefined && tab === "workflow",
	});
	const tests = useQuery({
		...listPracticeTestsOptions({
			path: { workspaceSlug },
			query: { practiceId, page: testPage },
			...inlinePasskey,
		}),
		enabled: practiceSlug !== undefined && tab === "tests",
	});
	const trial = useOwnPracticeTest(
		workspaceSlug,
		tab === "tests" && practiceSlug !== undefined ? trialId : undefined,
	);

	return {
		member,
		admin,
		workflow,
		versions,
		standings,
		feedbackMode,
		guideOptions,
		settings,
		files,
		tests,
		trial,
	};
}

export function usePracticeEditorReads(workspaceSlug: string, enabled: boolean) {
	const path = { workspaceSlug };
	const definition = useQuery({
		...getPracticeDefinitionOptionsOptions({ path, ...inlinePasskey }),
		enabled,
	});
	const groups = useQuery({ ...listPracticeGroupsOptions({ path, ...inlinePasskey }), enabled });
	return { definition, groups };
}

export function useMemberPracticeList(workspaceSlug: string) {
	return useQuery(listMemberPracticesOptions({ path: { workspaceSlug } }));
}

export function useOwnPracticeTest(workspaceSlug: string, trialId: string | undefined) {
	return useQuery({
		...getPracticeTrialOptions({
			path: { workspaceSlug, trialId: trialId ?? "" },
			...inlinePasskey,
		}),
		enabled: trialId !== undefined,
		refetchInterval: ({ state }) =>
			state.data?.status === "RUNNING" || state.data?.status === "QUEUED" ? 3000 : false,
	});
}

export function useWorkspacePracticeComparison(
	workspaceSlug: string,
	window: AcrossWorkspaceWindow,
) {
	const overview = useQuery(overviewRead(workspaceSlug));
	const figures = useQuery({
		...figuresRead(workspaceSlug, window),
		placeholderData: keepSameSubject({ workspaceSlug }),
	});
	return { overview, figures };
}

export function usePracticeActivity(
	workspaceSlug: string,
	range: ReviewRange,
	enabled: boolean,
	includeWeeks = true,
) {
	const now = useNow();
	const path = { workspaceSlug };
	const query =
		range === ALL_TIME
			? { allTime: true }
			: {
					from: reviewRangeStart(now, range),
					to: new Date((Math.floor(now / UTC_DAY_MS) + 1) * UTC_DAY_MS),
				};
	const activity = useQuery({
		...getPracticeActivityOptions({ path, query }),
		enabled: enabled && includeWeeks,
		staleTime: WORKSPACE_STALE_MS,
	});
	const current = useQuery({
		...getReviewOverviewOptions({ path, query: { ...query, liveOnly: true } }),
		enabled,
		staleTime: WORKSPACE_STALE_MS,
	});
	return { activity, current };
}

export function usePracticeReviewPeriods(workspaceSlug: string, enabled = true) {
	const days = 30;
	const day = 24 * 60 * 60 * 1000;
	const midnight = (Math.floor(useNow() / day) + 1) * day;
	const cut = midnight - days * day;
	const path = { workspaceSlug };
	const previous = useQuery({
		...getReviewOverviewOptions({
			path,
			query: { liveOnly: true, from: new Date(cut - days * day), to: new Date(cut) },
			...inlinePasskey,
		}),
		enabled,
		staleTime: WORKSPACE_STALE_MS,
	});
	const current = useQuery({
		...getReviewOverviewOptions({
			path,
			query: { liveOnly: true, from: new Date(cut), to: new Date(midnight) },
			...inlinePasskey,
		}),
		enabled,
		staleTime: WORKSPACE_STALE_MS,
	});
	return { previous, current };
}

export function useOwnPracticeResults(workspaceSlug: string, practiceSlug: string) {
	const options = listOwnResultsInfiniteOptions({
		path: { workspaceSlug },
		query: { practiceSlug, sort: "NEWEST", size: 25 },
	});
	const results = useInfiniteQuery({ ...options, ...offsetPageParams });
	useQueryReadRefusal(options.queryKey, results.isError, results.error);
	return results;
}

export function useOwnPracticeResult(workspaceSlug: string, resultId: string | undefined) {
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId: resultId ?? "" } });
	const result = useQuery({ ...options, enabled: resultId !== undefined });
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
	return result;
}

export function useOwnPracticeStanding(workspaceSlug: string, practiceSlug: string) {
	const options = getOwnPracticeStandingsOptions({ path: { workspaceSlug } });
	const standings = useQuery({
		...options,
		select: (rows) => rows.find(({ slug }) => slug === practiceSlug),
	});
	useQueryReadRefusal(options.queryKey, standings.isError, standings.error);
	return standings.isSuccess ? standings.data : undefined;
}
