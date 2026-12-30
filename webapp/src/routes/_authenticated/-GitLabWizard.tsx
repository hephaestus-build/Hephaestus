import { useMutation } from "@tanstack/react-query";
import { OctagonXIcon } from "lucide-react";
import {
	type ReactNode,
	type SubmitEvent,
	useEffect,
	useId,
	useReducer,
	useRef,
	useState,
} from "react";
import {
	validateGitLabTokenMutation,
	listGitLabGroupsMutation,
	listGitLabProjectsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CreateWorkspaceRequest, ReconnectGitLabRequest } from "@/api/types.gen";
import { ConfigureWorkspaceStep } from "@/areas/workspaces/create-workspace/ConfigureWorkspaceStep";
import { ConnectGitLabStep } from "@/areas/workspaces/create-workspace/ConnectGitLabStep";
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
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { providerGrammar } from "@/integrations/items/grammar";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

import { credentialConfirmation, useCredentialDraft } from "./-credential-confirmation";

const tool = providerGrammar({ kinds: [] }).source({ provider: "GITLAB" }).name;
const STEP_META: Record<WizardStep, { title: string; description: string }> = {
	1: {
		title: `Connect to ${tool}`,
		description: `Enter an access token for the ${tool} instance you will monitor.`,
	},
	2: { title: "Select a group", description: `Choose the ${tool} group to monitor.` },
	3: {
		title: "Configure workspace",
		description: "Name your workspace and choose which projects it monitors.",
	},
};

type GitLabWizardProps = {
	serverUrl: string;
	headingId: string;
	back: ReactNode;
	draft: Parameters<typeof useCredentialDraft>[0];
	write: { isPending: boolean; error: unknown; reset: () => void };
} & (
	| { onCreate: (body: CreateWorkspaceRequest) => void }
	| { workspaceSlug: string; onConnect: (body: ReconnectGitLabRequest) => void }
);

export function GitLabWizard(props: GitLabWizardProps) {
	const { serverUrl, headingId, back, write } = props;
	const connecting = "onConnect" in props;
	const stored = useCredentialDraft(props.draft);
	const [saved, setSaved] = useState(
		stored && "groupId" in stored && stored.serverUrl === serverUrl ? stored : undefined,
	);
	const [state, dispatch] = useReducer(wizardReducer, serverUrl, createInitialWizardState);
	const detailsFormId = useId();
	const heading = useRef<HTMLHeadingElement>(null);
	const focusStep = useFocusOnLeave(heading);

	const tokenValidation = useMutation({
		...validateGitLabTokenMutation(),
		gcTime: 0,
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

	const confirmation = credentialConfirmation(
		write,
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
		if (!canSubmit || !state.selectedGroup || write.isPending) {
			return;
		}
		const group = {
			accountId: state.selectedGroup.id,
			accessToken: state.accessToken,
			serverUrl,
			...projectSelectionOf(state),
		};
		if (connecting) {
			props.onConnect({ kind: "GITLAB", ...group, groupPath: state.selectedGroup.fullPath });
		} else if (details.success) {
			props.onCreate({
				kind: "GITLAB",
				...group,
				accountLogin: state.selectedGroup.fullPath,
				...details.data,
			});
		}
	};

	if (confirmation) {
		return confirmation;
	}

	const meta =
		connecting && state.step === 3
			? {
					title: `Choose ${tool} projects`,
					description: `Check the group and projects before you connect ${tool}.`,
				}
			: STEP_META[state.step];
	const wizardContextValue = { state, dispatch };
	const action = connecting ? `Connect ${tool}` : "Create workspace";
	const progress = connecting ? "Connecting…" : "Creating…";
	const isTransitioning = state.step === 1 && groups.isPending;

	return (
		<PageLayout width="reading">
			<PageHeader headingRef={heading} headingId={headingId} back={back} {...meta} />
			<div aria-live="polite" className="sr-only">
				Step {state.step} of 3
			</div>
			<WizardStepIndicator currentStep={state.step} />

			<section data-agent-hidden={connecting || undefined} aria-labelledby={headingId}>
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
							workspaceSlug={connecting ? props.workspaceSlug : undefined}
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
							`${tool} did not return your groups. Try again in a moment.`,
						)}
					</AlertDescription>
				</Alert>
			)}

			<div key={state.step} ref={focusStep} className="flex flex-wrap justify-end gap-2">
				{state.step > 1 && (
					<Button variant="outline" onClick={handleBack} disabled={write.isPending}>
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
						<Button pending={write.isPending} type="submit" disabled={!canSubmit}>
							{write.isPending ? progress : action}
						</Button>
					</form>
				)}
			</div>
		</PageLayout>
	);
}
