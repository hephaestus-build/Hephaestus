import { useQuery, useQueryClient } from "@tanstack/react-query";

import { listManagedEntriesOptions } from "@/api/@tanstack/react-query.gen";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Every outcome, activity and resource of a workspace, in every state. */
export function useManagedEntries(workspaceSlug: string) {
	const options = listManagedEntriesOptions({ path: { workspaceSlug } });
	const read = useQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return read;
}

/** What a write of one entry changes in its workspace. A published version is not here: its text stays. */
const LEARNING_READS: ReadonlySet<string> = new Set([
	"listManagedEntries",
	"getLearningDraft",
	"listLearningVersions",
	"listLearningReleases",
	"listOfferedLearning",
	"getOfferedLearning",
	"listLearningOutcomes",
	"listLearningActivities",
	"listLearningResources",
	"getLearningEntry",
	"listWorkspaceGoals",
]);

/** Says why the server refused a change. Read again first, so that the page already shows what another admin did. */
export function showLearningRefusal(title: string, error: unknown) {
	if (isProblemType(error, "changed-since-shown")) {
		toast.warning(title, {
			description:
				"Another admin made a change after you opened this page. You see it now. Check it, then try again.",
		});
	} else {
		toast.error(title, { description: problemDetailOf(error) });
	}
}

/** Reads Learning again after a write, and says why the server refused one. */
export function useLearningRefresh(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const refresh = async () => invalidateWorkspaceReads(queryClient, workspaceSlug, LEARNING_READS);
	return {
		refresh,
		/** The page shows what the server has before it says that the change was refused. */
		reportRefusal: (title: string) => async (error: unknown) => {
			await refresh();
			showLearningRefusal(title, error);
		},
	};
}
