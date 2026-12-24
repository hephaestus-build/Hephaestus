import { useMutation, useQueryClient } from "@tanstack/react-query";

import {
	leaveTeamProjectMutation,
	listMyTeamProjectsOptions,
} from "@/api/@tanstack/react-query.gen";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { resetWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** Every read of a team's own page that a person loses with their place in it. */
const TEAM_READS: ReadonlySet<string> = new Set([
	"listTeamProjects",
	"getTeamProject",
	"listTeamVersions",
	"getTeamVersion",
	"listTeamReviews",
	"getTeamReview",
	"getTeamReviewFileCoverage",
	"listTeamReviewResults",
	"compareTeamReview",
	"getTeamDiscussion",
	"listTeamDecisions",
]);

/** No answer, or a server failure, can come after the server took the person out, so it does not say that they stay. */
function leaveErrorOf(error: unknown): string {
	const status = problemStatusOf(error);
	return status === undefined || status >= 500
		? "We could not confirm that you left the team. Try again."
		: problemDetailOf(error);
}

/** The reader leaves one team project. `leaveTeamPages` runs once they are out, before their reads of the team go. */
export function useLeaveTeamProject(
	workspaceSlug: string,
	team: { id: string; name?: string },
	leaveTeamPages?: () => Promise<void>,
) {
	const queryClient = useQueryClient();
	const left = async () => {
		toast.success(team.name === undefined ? "You left the team" : `You left Team ${team.name}`);
		await leaveTeamPages?.();
		// The other teams stay on the page, each with what its own leave answered.
		const { queryKey } = listMyTeamProjectsOptions({ path: { workspaceSlug } });
		await queryClient.cancelQueries({ queryKey });
		queryClient.setQueryData(queryKey, (teams) => teams?.filter(({ id }) => id !== team.id));
		await Promise.all([
			queryClient.invalidateQueries({ queryKey }),
			resetWorkspaceReads(queryClient, workspaceSlug, TEAM_READS),
		]);
	};
	const leave = useMutation({
		...leaveTeamProjectMutation(),
		onSuccess: left,
		// The person left and only the recovery record waits.
		onError: async (error) => (isProblemType(error, "journal-pending") ? left() : undefined),
	});
	return {
		pending: leave.isPending,
		error: leave.isError ? leaveErrorOf(leave.error) : undefined,
		send: () => leave.mutate({ path: { workspaceSlug, teamId: team.id } }),
	};
}
