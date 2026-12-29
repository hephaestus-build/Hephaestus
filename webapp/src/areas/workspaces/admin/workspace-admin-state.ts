import type { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { combinePanelStates } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import {
	retainedReadFailure,
	type RetainedReadState,
} from "@/runtime/tanstack-query/retained-read";

/** Access errors take priority. One press retries the failed reads, including a failed refresh. */
export function workspaceAdminState(
	access: ReturnType<typeof useWorkspaceAccess>,
	read: RetainedReadState,
): RetainedReadState {
	const hasWorkspace = hasText(access.adminWorkspaceSlug);
	if (access.error !== undefined) {
		const failure = hasWorkspace ? retainedReadFailure(read) : undefined;
		const accessFailure = {
			status: "error" as const,
			error: access.error,
			pending: access.retryPending,
			onRetry: access.refetch,
		};
		return failure === undefined
			? accessFailure
			: combinePanelStates([accessFailure, { ...failure, status: "error" }]);
	}
	if (!hasWorkspace || (access.isLoading && read.status !== "error")) {
		return { status: "loading" };
	}
	return read;
}
