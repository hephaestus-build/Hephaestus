import { useMutation, useQueries, useQuery } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";

import {
	claimGitHubInstallationMutation,
	listWorkspacesOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	GitHubInstallationSetupPage,
	type GitHubInstallationSetupState,
} from "@/areas/organizations/workspaces/create-workspace/GitHubInstallationSetupPage";
import { hasMinimumWorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";
import { serverUnreachable, workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

export const Route = createFileRoute("/github/installations/$installationId/setup")({
	staticData: { surface: "auth" },
	head: () => ({
		meta: [
			{ title: pageTitle("GitHub App setup") },
			{ name: "robots", content: "noindex, nofollow" },
		],
	}),
	validateSearch: (search): { code?: string } => ({
		code: typeof search.code === "string" && search.code.length > 0 ? search.code : undefined,
	}),
	component: GitHubInstallationSetupRoute,
});

function GitHubInstallationSetupRoute() {
	const { installationId } = Route.useParams();
	const { code } = Route.useSearch();
	const { isAuthenticated, isLoading, login } = useAuth();
	const id = Number(installationId);
	const complete = Number.isSafeInteger(id) && id > 0 && code !== undefined;

	const workspaces = useQuery({
		...listWorkspacesOptions(),
		enabled: complete && isAuthenticated && !isLoading,
	});
	// The server connects GitHub only to an active workspace.
	const active = (workspaces.data ?? []).filter(({ status }) => status === "ACTIVE");
	// The list does not say the person's role, so each workspace answers for itself.
	const memberships = useQueries({
		queries: active.map(({ workspaceSlug }) => workspaceMembershipQueryOptions(workspaceSlug)),
	});
	// A refusal is no membership. A server that cannot answer is no verdict on the person.
	const unread = memberships.find((read) => read.isError && serverUnreachable(read.error));

	const navigate = useNavigate();
	const claim = useMutation({
		...claimGitHubInstallationMutation(),
		onSuccess: ({ workspaceSlug }) => {
			void navigate({
				to: "/w/$workspaceSlug/admin/integrations",
				params: { workspaceSlug },
				replace: true,
			});
		},
	});

	let state: GitHubInstallationSetupState;
	if (!complete) {
		state = { status: "invalid" };
	} else if (isLoading) {
		state = { status: "loading" };
	} else if (!isAuthenticated) {
		state = { status: "signed-out", onSignIn: () => login() };
	} else if (workspaces.isError) {
		state = { status: "error", error: workspaces.error, ...readRetry(workspaces) };
	} else if (unread) {
		state = { status: "error", error: unread.error, ...readRetry(unread) };
	} else if (workspaces.isPending || memberships.some((read) => read.isPending)) {
		state = { status: "loading" };
	} else {
		const administered = active.filter((_, index) =>
			hasMinimumWorkspaceRole(memberships[index]?.data?.role, "ADMIN"),
		);
		state =
			administered.length === 0
				? { status: "no-workspace" }
				: {
						status: "choose",
						workspaces: administered.map(({ workspaceSlug, displayName }) => ({
							slug: workspaceSlug,
							name: displayName,
						})),
						// Also after the answer, until the workspace opens.
						connecting: claim.isPending || claim.isSuccess,
						error: claim.isError
							? problemDetailOf(claim.error, "GitHub did not confirm the installation.")
							: undefined,
						onConnect: (workspaceSlug) =>
							claim.mutate({ path: { installationId: id }, body: { code, workspaceSlug } }),
					};
	}

	return <GitHubInstallationSetupPage state={state} />;
}
