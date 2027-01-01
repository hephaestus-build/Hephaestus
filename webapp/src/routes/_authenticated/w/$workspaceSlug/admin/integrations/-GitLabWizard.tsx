import { useMutation } from "@tanstack/react-query";
import { useEffect, useId, useReducer, useState } from "react";
import {
	validateGitLabTokenMutation,
	listGitLabGroupsMutation,
	listGitLabProjectsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ReconnectGitLabRequest } from "@/api/types.gen";
import { GitLabConnectSteps } from "@/areas/context/connections/admin/integrations/gitlab-setup/GitLabConnectSteps";
import {
	createInitialWizardState,
	hasProjectChoice,
	isForCurrentGroup,
	isForCurrentToken,
	projectSelectionOf,
	wizardReducer,
} from "@/areas/context/connections/admin/integrations/gitlab-setup/wizard-context";
import { WorkspaceGitLabSetup } from "@/areas/context/connections/admin/integrations/WorkspaceGitLabSetup";
import { usePagedChoices } from "@/areas/context/connections/hooks/use-paged-choices";
import type { LevelHeaderProps } from "@/components/patterns/details/drawer/LevelHeader";
import { providerGrammar } from "@/integrations/items/grammar";

import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";

const tool = providerGrammar({ kinds: [] }).source({ provider: "GITLAB" }).name;

interface GitLabWizardProps {
	serverUrl: string;
	/** What the level adds, as its button on the list says it. */
	title: string;
	header: Pick<LevelHeaderProps, "nested" | "path">;
	draft: Parameters<typeof useCredentialDraft>[0];
	write: { isPending: boolean; error: unknown; reset: () => void };
	onConnect: (body: ReconnectGitLabRequest) => void;
}

export function GitLabWizard(props: GitLabWizardProps) {
	const { serverUrl, title, header, write } = props;
	const headingId = useId();
	const stored = useCredentialDraft(props.draft);
	const [saved, setSaved] = useState(
		stored && "groupId" in stored && stored.serverUrl === serverUrl ? stored : undefined,
	);
	const [state, dispatch] = useReducer(wizardReducer, serverUrl, createInitialWizardState);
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

	const confirmation = credentialConfirmation(
		write,
		headingId,
		state.selectedGroup
			? {
					serverUrl,
					groupId: state.selectedGroup.id,
					details: {
						projectScope: state.projectScope,
						selectedProjectIds: [...state.selectedProjectIds, ...state.unlistedProjectIds],
					},
				}
			: undefined,
	);

	const handleNext = () => {
		if (state.step === 2 && state.selectedGroup) {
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

	const handleConnect = () => {
		if (!state.selectedGroup || !hasProjectChoice(state) || write.isPending) {
			return;
		}
		props.onConnect({
			kind: "GITLAB",
			accountId: state.selectedGroup.id,
			accessToken: state.accessToken,
			serverUrl,
			...projectSelectionOf(state),
			groupPath: state.selectedGroup.fullPath,
		});
	};

	if (confirmation) {
		return confirmation;
	}

	return (
		<WorkspaceGitLabSetup
			level={header}
			title={title}
			tool={tool}
			headingId={headingId}
			setup={{ status: "ready" }}
			serverUrl={serverUrl}
		>
			<GitLabConnectSteps
				state={state}
				dispatch={dispatch}
				headingId={headingId}
				checking={tokenValidation.isPending}
				checkError={
					tokenValidation.isError && isForCurrentToken(state, tokenValidation.variables.body)
						? tokenValidation.error
						: undefined
				}
				onCheck={(body) => {
					// A new check drops the answer to an earlier token, and the groups that it read.
					tokenValidation.reset();
					groups.reset();
					tokenValidation.mutate(
						{ body },
						{
							// The step goes on only when the token also reads its groups.
							onSuccess: () =>
								groups.readFirstPage(body, () =>
									dispatch({ type: "ADVANCE_TO_GROUPS", request: body }),
								),
						},
					);
				}}
				groups={groups}
				loadingGroups={state.step === 1 && groups.isPending}
				projects={projects}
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
				connecting={write.isPending}
				onNext={handleNext}
				onBack={handleBack}
				onConnect={handleConnect}
			/>
		</WorkspaceGitLabSetup>
	);
}
