import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, Navigate, useNavigate } from "@tanstack/react-router";
import { ArrowLeftIcon, OctagonXIcon } from "lucide-react";
import {
	type ReactNode,
	type SubmitEvent,
	useEffect,
	useId,
	useReducer,
	useRef,
	useState,
} from "react";
import { flushSync } from "react-dom";
import { toast } from "@/lib/toast";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";
import { credentialLoader } from "@/routes/_authenticated/-credential-loader";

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
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { pageHead } from "@/lib/page-title";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { firstNonBlank, hasText } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/workspaces/new/gitlab")({
	head: pageHead("Connect GitLab"),
	loader: credentialLoader,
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

function BackToProviders() {
	return (
		<Link
			to="/workspaces/new"
			className="mb-6 inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground"
		>
			<ArrowLeftIcon className="size-3.5" />
			Back
		</Link>
	);
}

/**
 * Shown when no GitLab sign-in is configured for the instance workspaces are created on, so there is
 * nothing to link. An admin must add a GitLab login provider for it first (Instance administration → Login
 * providers).
 */
function NoGitLabProviderNotice({
	serverUrl,
	isAppAdmin,
}: {
	serverUrl: string;
	isAppAdmin: boolean;
}) {
	return (
		<div className="mx-auto w-full max-w-2xl">
			<BackToProviders />
			<div className="space-y-4">
				<h1 className="type-display text-3xl">GitLab sign-in is not configured</h1>
				<p className="text-muted-foreground">
					GitLab workspaces are created on {serverUrl}. That instance has no GitLab login provider,
					so you cannot connect a GitLab account there yet.
					{isAppAdmin
						? " Add one to turn on GitLab sign-in."
						: " Ask an instance admin to add one (Instance administration → Login providers)."}
				</p>
				{isAppAdmin && (
					<Link to="/admin/login-providers" className={buttonVariants({ className: "w-fit" })}>
						Manage login providers
					</Link>
				)}
			</div>
		</div>
	);
}

/**
 * Prompts the user to link their GitLab account on the instance workspaces are created on, via re-login
 * linking: a top-level redirect to that instance that attaches the identity to the current account.
 */
function GitLabLinkPrompt({
	serverUrl,
	providers,
	linkAccount,
}: {
	serverUrl: string;
	providers: GitLabProvider[];
	linkAccount: (alias: string) => void;
}) {
	const multiple = providers.length > 1;
	return (
		<div className="mx-auto w-full max-w-2xl">
			<BackToProviders />
			<div className="space-y-4">
				<div className="space-y-1.5">
					<h1 className="type-display text-3xl">Connect your GitLab account</h1>
					<p className="text-muted-foreground">
						To create a GitLab workspace, connect your GitLab account on {serverUrl} first.
						Hephaestus sends you to GitLab to sign in, then adds that identity to your current
						account.
					</p>
				</div>
				<div className="flex flex-col items-start gap-2">
					{providers.map((provider) => (
						<Button
							key={provider.registrationId}
							onClick={() => linkAccount(provider.registrationId)}
						>
							{multiple ? `Connect ${provider.displayName}` : "Connect GitLab account"}
						</Button>
					))}
				</div>
			</div>
		</div>
	);
}

/** Keyed on the step, so each step's heading mounts fresh and takes focus for a screen reader to announce. */
function StepHeading({ children }: { children: ReactNode }) {
	const headingRef = useRef<HTMLHeadingElement>(null);
	useEffect(() => {
		headingRef.current?.focus();
	}, []);
	return (
		<h1
			id="wizard-heading"
			ref={headingRef}
			tabIndex={-1}
			className="type-display text-3xl focus-visible:outline-hidden"
		>
			{children}
		</h1>
	);
}

function GitLabWizardPage() {
	const { linkAccount, linkedProviders, isAppAdmin } = useAuth();

	const {
		data: providers,
		isLoading: providersLoading,
		isError: providersError,
	} = useQuery({
		...getProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});

	const {
		data: identityProviders,
		isLoading: identityProvidersLoading,
		isError: identityProvidersError,
	} = useQuery({
		...listIdentityProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});

	if (providersLoading || identityProvidersLoading) {
		return (
			<div className="mx-auto w-full max-w-2xl">
				<BackToProviders />
				<GitLabWizardSkeleton />
			</div>
		);
	}
	if (providersError || identityProvidersError) {
		return (
			<div className="mx-auto w-full max-w-2xl">
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>We could not load the GitLab setup</AlertTitle>
					<AlertDescription>
						We could not check which providers are available. Reload the page to try again.
					</AlertDescription>
				</Alert>
			</div>
		);
	}
	const serverUrl = providers?.available.find((provider) => provider.kind === "GITLAB")?.setupUrl;
	if (!hasText(serverUrl)) {
		return <Navigate to="/workspaces/new" />;
	}

	// Workspaces are created on the one GitLab instance the server syncs, and owned by the account's
	// identity there. The server sends every URL here as an origin, so plain comparison matches.
	const instanceLogins: GitLabProvider[] = (identityProviders ?? []).flatMap((p) =>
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

	if (!linked && instanceLogins.length === 0) {
		return <NoGitLabProviderNotice serverUrl={serverUrl} isAppAdmin={isAppAdmin} />;
	}
	if (!linked) {
		return (
			<GitLabLinkPrompt
				serverUrl={serverUrl}
				providers={instanceLogins}
				linkAccount={linkAccount}
			/>
		);
	}

	return <GitLabWizard serverUrl={serverUrl} />;
}

/** Mounted once the server has named its GitLab instance, so no request goes anywhere else. */
function GitLabWizard({ serverUrl }: { serverUrl: string }) {
	const stored = useCredentialDraft(Route.useLoaderData());
	const [saved, setSaved] = useState(
		stored && "groupId" in stored && stored.serverUrl === serverUrl ? stored : undefined,
	);
	const unverified = useRef(new Set<number>());
	const [state, dispatch] = useReducer(wizardReducer, serverUrl, createInitialWizardState);
	const [showDetailErrors, setShowDetailErrors] = useState(false);
	const detailsFormId = useId();
	const queryClient = useQueryClient();
	const navigate = useNavigate();
	const stepAnnouncement = `Step ${state.step} of 3: ${STEP_META[state.step].title}`;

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
	// A different token can see fewer projects. Restore each choice just once, when GitLab
	// returns that project on a page or in a search with this token.
	const page = projects.choices.status === "ready" ? projects.choices.items : undefined;
	useEffect(() => {
		if (page) {
			for (const { id } of page) {
				if (unverified.current.delete(id)) {
					dispatch({ type: "SET_PROJECT_SELECTED", projectId: id, selected: true });
				}
			}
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
		"wizard-heading",
		state.selectedGroup
			? {
					serverUrl,
					groupId: state.selectedGroup.id,
					details: {
						displayName: state.displayName,
						workspaceSlug: state.workspaceSlug,
						slugManuallyEdited: state.slugManuallyEdited,
						projectScope: state.projectScope,
						selectedProjectIds: state.selectedProjectIds,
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
			unverified.current = new Set(draft?.selectedProjectIds);
			dispatch({ type: "ADVANCE_TO_CONFIGURE", draft });
			setSaved(undefined);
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
			setShowDetailErrors(false);
		}
		dispatch({ type: "GO_BACK" });
	};

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (!canSubmit || !state.selectedGroup || createWorkspace.isPending) {
			return;
		}
		if (!details.success) {
			flushSync(() => setShowDetailErrors(true));
			const firstInvalid = [...event.currentTarget.elements].find(
				(element) => element.getAttribute("aria-invalid") === "true",
			);
			if (firstInvalid instanceof HTMLElement) {
				firstInvalid.focus();
			}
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
		<div className="mx-auto w-full max-w-2xl">
			{/* Visually hidden live region for screen reader step announcements */}
			<div aria-live="polite" aria-atomic="true" className="sr-only">
				{stepAnnouncement}
			</div>

			<Link
				to="/workspaces/new"
				className="mb-6 inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground"
				aria-label="Back to provider selection"
			>
				<ArrowLeftIcon className="size-3.5" />
				Back
			</Link>

			<div className="mb-6 space-y-1.5">
				<StepHeading key={state.step}>{meta.title}</StepHeading>
				<p className="text-muted-foreground">{meta.description}</p>
			</div>

			<WizardStepIndicator currentStep={state.step} />

			<div className="mt-6" role="region" aria-labelledby="wizard-heading">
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
							showErrors={showDetailErrors}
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
			</div>

			{state.step === 1 && groups.choices.status === "error" && (
				<Alert variant="destructive" className="mt-4">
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

			<div className="mt-6 flex justify-end gap-2">
				{state.step > 1 && (
					<Button
						variant="outline"
						onClick={handleBack}
						disabled={isCreating}
						aria-label="Back to previous step"
					>
						Back
					</Button>
				)}
				{state.step < 3 && (
					<Button
						pending={isTransitioning}
						onClick={handleNext}
						disabled={
							(state.step === 1 && !canAdvanceFromStep1) ||
							(state.step === 2 && !canAdvanceFromStep2) ||
							isTransitioning
						}
					>
						Next
					</Button>
				)}
				{state.step === 3 && (
					// The name and slug fields join this form by `formId`; `ConfigureWorkspaceStep` says why.
					<form id={detailsFormId} noValidate onSubmit={handleSubmit} className="contents">
						<Button pending={isCreating} type="submit" disabled={!canSubmit || isCreating}>
							Create workspace
						</Button>
					</form>
				)}
			</div>
		</div>
	);
}
