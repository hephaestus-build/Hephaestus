import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, Navigate, useNavigate } from "@tanstack/react-router";
import { useId } from "react";
import {
	createWorkspaceMutation,
	getProvidersOptions,
	listIdentityProvidersOptions,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceListItem } from "@/api/types.gen";
import { GitLabWizardSkeleton } from "@/areas/workspaces/create-workspace/CreateWorkspaceSkeletons";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { pageHead } from "@/lib/page-title";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { firstNonBlank, hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { GitLabWizard } from "@/routes/_authenticated/-GitLabWizard";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/workspaces/new/gitlab")({
	head: pageHead("Connect GitLab"),
	// A route's loader is in the entry, so the code that reads the draft loads with the form.
	loader: async (options) => {
		const { credentialLoader } = await import("@/routes/_authenticated/-credential-loader");
		return credentialLoader(options);
	},
	// The page consumes the draft. A cached answer would bring it back on a later visit.
	gcTime: 0,
	component: GitLabWizardPage,
});

interface GitLabProvider {
	registrationId: string;
	displayName: string;
}

const backToProviders = (
	<PageBackLink render={<Link to="/workspaces/new" />}>Back to provider selection</PageBackLink>
);

function GitLabWizardPage() {
	const { linkAccount, linkedProviders, isAppAdmin } = useAuth();
	const headingId = useId();
	const draft = Route.useLoaderData();
	const retryRef = useFocusOnLeave(headingId);
	const queryClient = useQueryClient();
	const navigate = useNavigate();
	const createWorkspace = useMutation({
		...createWorkspaceMutation(),
		gcTime: 0,
		onSuccess: (data) => {
			queryClient.setQueryData<WorkspaceListItem[]>(listWorkspacesQueryKey(), (workspaces) => [
				...(workspaces ?? []),
				// Nothing is public yet, and the creator is its first owner; the refetch below says what the server reads.
				{
					...data,
					publishesPublicActivity: false,
					sites: [],
					workSources: [],
					activitySources: [],
					onlyOwner: true,
					linkHosts: [],
				},
			]);
			toast.success(`Workspace “${data.displayName}” created`);
			void navigate({
				to: "/w/$workspaceSlug",
				params: { workspaceSlug: data.workspaceSlug },
			});
		},
		onError: (error) => {
			if (stepUpChallengeOf(error)) {
				return;
			}
			toast.error(problemDetailOf(error, "We could not create the workspace. Try again."));
		},
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		},
	});

	const providers = useQuery({
		...getProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});
	const identityProviders = useQuery({
		...listIdentityProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});

	const setup = combinePanelStates([queryLoadState(providers), queryLoadState(identityProviders)]);
	if (setup.status !== "ready") {
		return (
			<PageLayout width="reading">
				<PageHeader headingId={headingId} back={backToProviders} title="Connect GitLab" />
				{setup.status === "loading" ? (
					<GitLabWizardSkeleton />
				) : (
					<QueryErrorAlert
						title="We could not load the GitLab setup"
						{...setup}
						retryRef={retryRef}
					/>
				)}
			</PageLayout>
		);
	}
	const serverUrl = providers.data?.available.find(
		(provider) => provider.kind === "GITLAB",
	)?.setupUrl;
	if (!hasText(serverUrl)) {
		return <Navigate to="/workspaces/new" replace />;
	}

	// Workspaces are created on the one GitLab instance the server syncs, and owned by the account's
	// identity there. The server sends every URL here as an origin, so plain comparison matches.
	const instanceLogins: GitLabProvider[] = (identityProviders.data ?? []).flatMap((p) =>
		p.providerType === "GITLAB" && hasText(p.registrationId) && p.baseUrl === serverUrl
			? [
					{
						registrationId: p.registrationId,
						displayName: firstNonBlank(p.displayName) ?? p.registrationId,
					},
				]
			: [],
	);
	const linked = linkedProviders.some((p) => p.type === "GITLAB" && p.serverUrl === serverUrl);

	if (linked) {
		return (
			<GitLabWizard
				key={serverUrl}
				serverUrl={serverUrl}
				headingId={headingId}
				back={backToProviders}
				draft={draft}
				write={createWorkspace}
				onCreate={(body) => createWorkspace.mutate({ body })}
			/>
		);
	}

	if (instanceLogins.length === 0) {
		return (
			<PageLayout width="reading">
				<PageHeader
					back={backToProviders}
					headingId={headingId}
					title="GitLab sign-in is not configured"
					description={
						<>
							This instance has no sign-in provider for {serverUrl}.{" "}
							{isAppAdmin
								? "Add one to turn on GitLab sign-in."
								: "Ask an instance admin to add one."}
						</>
					}
				/>
				{isAppAdmin && (
					<Button className="self-start" render={<Link to="/admin/login-providers" />}>
						Manage sign-in providers
					</Button>
				)}
			</PageLayout>
		);
	}

	return (
		<PageLayout width="reading">
			<PageHeader
				headingId={headingId}
				back={backToProviders}
				title="Connect your GitLab account"
				description={
					<>
						Sign in at {serverUrl} to connect GitLab to your Hephaestus account. Then you can create
						a workspace.
					</>
				}
			/>
			<div className="flex flex-col items-start gap-2">
				{instanceLogins.map((provider) => (
					<Button
						key={provider.registrationId}
						onClick={() => linkAccount(provider.registrationId)}
					>
						{instanceLogins.length > 1
							? `Connect ${provider.displayName}`
							: "Connect GitLab account"}
					</Button>
				))}
			</div>
		</PageLayout>
	);
}
