import { useQueryClient } from "@tanstack/react-query";
import {
	cancelWorkspaceReads,
	invalidateWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** Publishing, dismissing and deleting can change the tags of practices and groups. */
const PRACTICE_READS = new Set([
	"listPractices",
	"listAdminPracticePages",
	"getReviewOverview",
	"getPracticeActivity",
	"listMemberPractices",
	"getAdminPracticePage",
	"getMemberPracticePage",
	"getPracticePageFiles",
	"listPracticeTests",
	"listPracticeGroups",
	"getPractice",
	"getPracticeWorkflow",
	"getPracticeGuidance",
	"listPracticeVersions",
	"listPracticeProposals",
	"listAdoptablePractices",
	"listPracticeReleases",
	"getPracticeRelease",
	"getFeedbackModeRollup",
]);

export function useRefreshPractices(workspaceSlug: string) {
	const queryClient = useQueryClient();
	return async () => {
		// A read started before the write must not refill its cache afterward.
		await cancelWorkspaceReads(queryClient, workspaceSlug, PRACTICE_READS);
		await invalidateWorkspaceReads(queryClient, workspaceSlug, PRACTICE_READS);
	};
}
