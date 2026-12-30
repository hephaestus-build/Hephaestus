import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, Navigate, useNavigate } from "@tanstack/react-router";
import { OctagonXIcon } from "lucide-react";
import { type SubmitEvent, useEffect, useId, useReducer, useRef, useState } from "react";
import { toast } from "@/lib/toast";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";

import {
	createWorkspaceMutation,
	getProvidersOptions,
	validateGitLabTokenMutation,
	listGitLabGroupsMutation,
	listGitLabProjectsMutation,
	listIdentityProvidersOptions,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceListItem } from "@/api/types.gen";
import { ConfigureWorkspaceStep } from "@/areas/workspaces/create-workspace/ConfigureWorkspaceStep";
import { ConnectGitLabStep } from "@/areas/workspaces/create-workspace/ConnectGitLabStep";
import { GitLabWizardSkeleton } from "@/areas/workspaces/create-workspace/CreateWorkspaceSkeletons";
import { ProjectScopeField } from "@/areas/workspaces/create-workspace/ProjectScopeField";
import { workspaceDetailsSchema } from "@/areas/workspaces/create-workspace/schemas";
import {
	NoGroupsFound,
	SelectGroupStep,
} from "@/areas/workspaces/create-workspace/SelectGroupStep";
import {
	createInitialWizardState,
	hasProjectChoice,
	isForCurrentGroup,
	isForCurrentToken,
	projectSelectionOf,
	WizardContext,
	type WizardStep,
	wizardReducer,
} from "@/areas/workspaces/create-workspace/wizard-context";
import { WizardStepIndicator } from "@/areas/workspaces/create-workspace/WizardStepIndicator";
import { usePagedChoices } from "@/areas/workspaces/hooks/use-paged-choices";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { pageHead } from "@/lib/page-title";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { firstNonBlank, hasText } from "@/lib/text";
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

const STEP_META: Record<WizardStep, { title: string; description: string }> = {
	1: {
		title: "Connect to GitLab",
		description: "Enter an access token for the GitLab instance you will monitor.",
	},
	2: { title: "Select a group", description: "Choose the GitLab group to monitor." },
	3: {
		title: "Configure workspace",
		description: "Name your workspace and choose which projects it monitors.",
	},
};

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
	const retryRef = useFocusOnLeave(headingId);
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
		return <GitLabWizard key={serverUrl} serverUrl={serverUrl} headingId={headingId} />;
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

/** Mounted once the server has named its GitLab instance, so no request goes anywhere else. */
function GitLabWizard({ serverUrl, headingId }: { serverUrl: string; headingId: string }) {
	const stored = useCredentialDraft(Route.useLoaderData());
	const [saved, setSaved] = useState(
		stored && "groupId" in stored && stored.serverUrl === serverUrl ? stored : undefined,
	);
	const [state, dispatch] = useReducer(wizardReducer, serverUrl, createInitialWizardState);
	const detailsFormId = useId();
	const queryClient = useQueryClient();
	const navigate = useNavigate();
	const heading = useRef<HTMLHeadingElement>(null);
	const focusStep = useFocusOnLeave(heading);

	const tokenValidation = useMutation({
		...validateGitLabTokenMutation(),
		onSuccess: (data, { body }) => {
			dispatch({ type: "SET_TOKEN_VALIDATION_RESULT", result: data, request: body });
		},
	});
	const groups = usePagedChoices(listGitLabGroupsMutation(), (body) =>
		isForCurrentToken(state, body),
	);
	const projects = usePagedChoices(listGitLabProjectsMutation(), (body) =>
		isForCurrentGroup(state, body),
	);
	const page = projects.choices.status === "ready" ? projects.choices.items : undefined;
	useEffect(() => {
		if (page) {
			dispatch({ type: "PROJECTS_LISTED", projectIds: page.map(({ id }) => id) });
		}
	}, [page]);

	const readsNoGroups =
		groups.choices.status === "ready" &&
		groups.choices.items.length === 0 &&
		groups.choices.page === 1 &&
		!groups.choices.hasNextPage &&
		!hasText(groups.choices.search);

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

	const confirmation = credentialConfirmation(
		createWorkspace,
		headingId,
		state.selectedGroup
			? {
					serverUrl,
					groupId: state.selectedGroup.id,
					details: {
						displayName: state.displayName,
						workspaceSlug: state.workspaceSlug,
						slugManuallyEdited: state.slugManuallyEdited,
						projectScope: state.projectScope,
						selectedProjectIds: [...state.selectedProjectIds, ...state.unlistedProjectIds],
					},
				}
			: undefined,
	);

	const canAdvanceFromStep1 = state.tokenValidationResult !== null;
	const canAdvanceFromStep2 = state.selectedGroup !== null;
	// A name or slug problem does not turn the button off: a press shows every problem and focuses the
	// first. A turned-off button cannot take focus, so it cannot say what stops it.
	const details = workspaceDetailsSchema.safeParse({
		displayName: state.displayName,
		workspaceSlug: state.workspaceSlug,
	});
	const canSubmit = state.step === 3 && state.selectedGroup !== null && hasProjectChoice(state);

	const handleNext = () => {
		if (state.step === 1 && canAdvanceFromStep1) {
			if (groups.isPending) {
				return;
			}
			const request = {
				accessToken: state.accessToken,
				serverUrl: state.serverUrl,
			};
			groups.readFirstPage(request, () => dispatch({ type: "ADVANCE_TO_GROUPS", request }));
		} else if (state.step === 2 && state.selectedGroup) {
			// The new token must first list the same group. A similar name is not enough.
			const draft = saved?.groupId === state.selectedGroup.id ? saved.details : undefined;
			dispatch({ type: "ADVANCE_TO_CONFIGURE", draft });
			if (draft) {
				setSaved(undefined);
			}
			if (draft?.projectScope === "SELECTED") {
				projects.readFirstPage({
					accessToken: state.accessToken,
					serverUrl,
					groupFullPath: state.selectedGroup.fullPath,
				});
			}
		}
	};

	const handleBack = () => {
		// Reset stale mutation state so old errors don't persist after back-navigation
		if (state.step === 2) {
			groups.reset();
		}
		// The projects belong to the group being left; a list still on its way is dropped with them.
		if (state.step === 3) {
			projects.reset();
		}
		dispatch({ type: "GO_BACK" });
	};

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (!canSubmit || !details.success || !state.selectedGroup || createWorkspace.isPending) {
			return;
		}
		createWorkspace.mutate({
			body: {
				workspaceSlug: details.data.workspaceSlug,
				displayName: details.data.displayName,
				accountLogin: state.selectedGroup.fullPath,
				accountId: state.selectedGroup.id,
				kind: "GITLAB",
				accessToken: state.accessToken,
				serverUrl: state.serverUrl,
				...projectSelectionOf(state),
			},
		});
	};

	if (confirmation) {
		return confirmation;
	}

	const meta = STEP_META[state.step];
	const wizardContextValue = { state, dispatch };
	const isTransitioning = state.step === 1 && groups.isPending;
	const isCreating = createWorkspace.isPending;
	return (
		<PageLayout width="reading">
			<PageHeader headingRef={heading} headingId={headingId} back={backToProviders} {...meta} />
			<div aria-live="polite" className="sr-only">
				Step {state.step} of 3
			</div>
			<WizardStepIndicator currentStep={state.step} />

			<section aria-labelledby={headingId}>
				<WizardContext value={wizardContextValue}>
					{/* Mounted before step 2, so a token that reads no groups is announced after its heading. */}
					<AlertRegion>{state.step === 2 && readsNoGroups && <NoGroupsFound />}</AlertRegion>
					{state.step === 1 && (
						<ConnectGitLabStep
							validating={tokenValidation.isPending}
							checkError={
								tokenValidation.isError && isForCurrentToken(state, tokenValidation.variables.body)
									? tokenValidation.error
									: undefined
							}
							onValidate={(body) => {
								// A new check drops the answer to an earlier token.
								tokenValidation.reset();
								tokenValidation.mutate({ body });
							}}
						/>
					)}
					{state.step === 2 && !readsNoGroups && (
						<SelectGroupStep
							choices={groups.choices}
							onSearch={groups.onSearch}
							onPreviousPage={groups.onPreviousPage}
							onNextPage={groups.onNextPage}
						/>
					)}
					{state.step === 3 && (
						<ConfigureWorkspaceStep
							formId={detailsFormId}
							projects={
								<ProjectScopeField
									scope={state.projectScope}
									onScopeChange={(scope) => {
										dispatch({ type: "SET_PROJECT_SCOPE", scope });
										// The list is read on first need; all projects needs none.
										if (scope === "SELECTED" && !projects.wasRead && state.selectedGroup) {
											projects.readFirstPage({
												accessToken: state.accessToken,
												serverUrl: state.serverUrl,
												groupFullPath: state.selectedGroup.fullPath,
											});
										}
									}}
									selectedIds={state.selectedProjectIds}
									unlistedCount={state.unlistedProjectIds.length}
									onSelectedChange={(projectId, selected) =>
										dispatch({ type: "SET_PROJECT_SELECTED", projectId, selected })
									}
									choices={projects.choices}
									onSearch={projects.onSearch}
									onPreviousPage={projects.onPreviousPage}
									onNextPage={projects.onNextPage}
								/>
							}
						/>
					)}
				</WizardContext>
			</section>

			{state.step === 1 && groups.choices.status === "error" && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>We could not load your groups</AlertTitle>
					<AlertDescription>
						{problemDetailOf(
							groups.choices.error,
							"GitLab did not return your groups. Try again in a moment.",
						)}
					</AlertDescription>
				</Alert>
			)}

			<div key={state.step} ref={focusStep} className="flex flex-wrap justify-end gap-2">
				{state.step > 1 && (
					<Button variant="outline" onClick={handleBack} disabled={isCreating}>
						Previous step
					</Button>
				)}
				{state.step < 3 && (
					<Button
						pending={isTransitioning}
						onClick={handleNext}
						disabled={
							(state.step === 1 && !canAdvanceFromStep1) ||
							(state.step === 2 && !canAdvanceFromStep2)
						}
					>
						{isTransitioning ? "Loading groups…" : "Next"}
					</Button>
				)}
				{state.step === 3 && (
					// The name and slug fields join this form by `formId`; `ConfigureWorkspaceStep` says why.
					<form id={detailsFormId} onSubmit={handleSubmit} className="contents">
						<Button pending={isCreating} type="submit" disabled={!canSubmit}>
							{isCreating ? "Creating…" : "Create workspace"}
						</Button>
					</form>
				)}
			</div>
		</PageLayout>
	);
}
