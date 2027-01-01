import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useMatch } from "@tanstack/react-router";

import { getWorkspaceOptions, listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { combinePanelStates, failedReadInFlight } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import {
	retainedReadFailure,
	type RetainedReadState,
} from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { accountName, workspaceIdentity } from "@/domain/people/account-name";
import { hasMinimumWorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

import { useActiveWorkspaceSlug } from "./use-active-workspace";

/** Member chrome follows the member list; administration outside it follows the verified target read. */
export function useWorkspaceAccess() {
	const {
		chromeWorkspaceSlug: memberWorkspaceSlug,
		chromeWorkspace: memberWorkspace,
		workspaces,
		isLoading: workspacesLoading,
		error: workspacesError,
		retryPending: workspacesRetryPending,
	} = useActiveWorkspaceSlug();
	const queryClient = useQueryClient();
	const { isAuthenticated, isLoading: authLoading, isAppAdmin, username } = useAuth();
	const match = useMatch({
		from: "/_authenticated/w/$workspaceSlug",
		shouldThrow: false,
	});
	const target = match?.context.administrationWorkspace;
	const administrationTarget = isAppAdmin ? target : undefined;
	// The target identity survives a pending or refused read; member chrome cannot take its place.
	const chromeWorkspaceSlug = administrationTarget === undefined ? memberWorkspaceSlug : undefined;
	const chromeWorkspace = administrationTarget === undefined ? memberWorkspace : undefined;
	const administrationOptions = getWorkspaceOptions({
		path: { workspaceSlug: administrationTarget?.workspaceSlug ?? "" },
	});
	const administrationQuery = useQuery({
		...administrationOptions,
		enabled: administrationTarget !== undefined,
	});
	useQueryReadRefusal(
		administrationOptions.queryKey,
		administrationQuery.isError,
		administrationQuery.error,
	);
	const administrationWorkspace =
		administrationTarget !== undefined &&
		(!administrationQuery.isError || problemIsRetryable(administrationQuery.error))
			? administrationQuery.data
			: undefined;

	const membershipQuery = useQuery({
		...workspaceMembershipQueryOptions(chromeWorkspaceSlug ?? ""),
		enabled: Boolean(chromeWorkspaceSlug) && isAuthenticated && !authLoading,
	});

	const membership = administrationTarget === undefined ? membershipQuery.data : undefined;
	const role = membership?.role;

	const accessQuery = administrationTarget === undefined ? membershipQuery : administrationQuery;
	// Pending while any failed read that Retry starts runs, whichever error shows meanwhile.
	const retryPending =
		failedReadInFlight(accessQuery) ||
		(administrationTarget === undefined && workspacesError !== null && workspacesRetryPending);

	return {
		chromeWorkspaceSlug,
		chromeWorkspace,
		workspaces,
		administrationWorkspace,
		administrationWorkspaceSlug: administrationTarget?.workspaceSlug,
		adminWorkspaceSlug:
			administrationTarget === undefined ? chromeWorkspaceSlug : administrationTarget.workspaceSlug,
		role,
		isAdmin: administrationWorkspace !== undefined || hasMinimumWorkspaceRole(role, "ADMIN"),
		// Sign-in usernames can name another linked identity; workspace activity needs this provider's login.
		selfLogin:
			chromeWorkspaceSlug === undefined || membershipQuery.isError
				? username
				: membership && (workspaceIdentity(membership.account)?.nativeLabel ?? undefined),
		userName: membership && accountName(membership.account),
		// Set by a workspace admin. Unknown until the reader's own membership has answered.
		hidden: membership?.hidden,
		isLoading:
			administrationTarget === undefined
				? workspacesLoading || membershipQuery.isLoading
				: administrationQuery.isLoading,
		error:
			(administrationTarget === undefined
				? (workspacesError ?? membershipQuery.error)
				: administrationQuery.error) ?? undefined,
		retryPending,
		refetch: () => {
			if (retryPending) {
				return;
			}
			if (administrationTarget === undefined) {
				// Only what failed reads again: a healthy read that failed now would take the error over
				// from the read still running, and re-enable Retry before it settles.
				if (workspacesError !== null) {
					void queryClient.refetchQueries(
						{ queryKey: listWorkspacesQueryKey(), exact: true },
						{ cancelRefetch: false },
					);
				}
				if (chromeWorkspaceSlug !== undefined && membershipQuery.isError) {
					void membershipQuery.refetch({ cancelRefetch: false });
				}
			} else {
				void administrationQuery.refetch({ cancelRefetch: false });
			}
		},
	};
}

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
