import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { readRetry } from "@/lib/panel-state";

import {
	forgetPersonalGoalMutation,
	getPersonalGoalOptions,
	getPersonalGoalQueryKey,
	listWorkspacesQueryKey,
	savePersonalGoalMutation,
} from "@/api/@tanstack/react-query.gen";

import { GoalSummary } from "@/areas/mentor/home/HomePage";
import {
	GoalEditor,
	type GoalEditorState,
	type GoalWriteFailure,
} from "@/areas/work/our-work/GoalEditor";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { problemStatusOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function HomeGoal() {
	const queryClient = useQueryClient();
	const goalQuery = useQuery(getPersonalGoalOptions());
	const [stale, setStale] = useState(false);
	const [editing, setEditing] = useState(false);
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const {
		workspaces,
		chromeWorkspace,
		isLoading: loadingWorkspaces,
		error: workspacesError,
		retryPending: retryingWorkspaces,
	} = useActiveWorkspaceSlug();

	// A 409 means the goal changed elsewhere: show the saved goal, and only then say so.
	const reloadChanged = async () => {
		await queryClient.refetchQueries({ queryKey: getPersonalGoalQueryKey() });
		setStale(true);
	};
	const save = useMutation({
		...savePersonalGoalMutation(),
		onMutate: () => setStale(false),
		onSuccess: (saved) => {
			queryClient.setQueryData(getPersonalGoalQueryKey(), saved);
			setEditing(false);
			toast.success("Goal saved");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 409) {
				void reloadChanged();
			}
		},
	});
	const forget = useMutation({
		...forgetPersonalGoalMutation(),
		onMutate: () => setStale(false),
		onSuccess: (forgotten) => {
			queryClient.setQueryData(getPersonalGoalQueryKey(), forgotten);
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
			} else if (problemStatusOf(error) === 409) {
				void reloadChanged();
			}
		},
	});

	let state: GoalEditorState;
	// The page waits for the workspaces: a Save before they are known would take the goal out of answers without a word.
	if (goalQuery.isPending || loadingWorkspaces) {
		state = { status: "loading" };
	} else if (goalQuery.isError) {
		state = {
			status: "error",
			error: goalQuery.error,
			...readRetry(goalQuery),
		};
	} else {
		state = {
			status: "ready",
			goal: goalQuery.data,
			workspaces: workspaces
				.filter((workspace) => workspace.status === "ACTIVE")
				.map((workspace) => ({
					workspaceSlug: workspace.workspaceSlug,
					workspaceName: workspace.displayName,
				})),
			workspacesFailed:
				workspacesError !== null && workspaces.length === 0
					? {
							error: workspacesError,
							pending: retryingWorkspaces,
							onRetry: () => {
								void queryClient.refetchQueries({ queryKey: listWorkspacesQueryKey() });
							},
						}
					: undefined,
			openWorkspaceSlug:
				chromeWorkspace?.status === "ACTIVE" ? chromeWorkspace.workspaceSlug : undefined,
			pending: pendingWrite(save.isPending, forget.isPending),
			stale,
			failed: failedWrite(save.error, forget.error),
		};
	}

	if (state.status === "ready" && !editing) {
		return (
			<GoalSummary
				words={state.goal.words}
				workspaceName={state.goal.usedIn?.workspaceName}
				onEdit={() => setEditing(true)}
			/>
		);
	}

	return (
		<>
			<GoalEditor
				state={state}
				onCancel={() => {
					setEditing(false);
					setStale(false);
					save.reset();
					forget.reset();
				}}
				onSave={(revision, words, workspaceSlug) => {
					forget.reset();
					save.mutate({ body: { revision, words, workspaceSlug } });
				}}
				onForget={(revision) => {
					save.reset();
					forget.mutate({ query: { revision } });
				}}
			/>
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
						forget.reset();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</>
	);
}

function pendingWrite(saving: boolean, forgetting: boolean): "save" | "forget" | undefined {
	if (saving) {
		return "save";
	}
	return forgetting ? "forget" : undefined;
}

/** A write that failed for a reason other than a changed goal or a sign-in that is too old. */
function failedWrite(saveError: unknown, forgetError: unknown): GoalWriteFailure | undefined {
	if (saveError !== null && problemStatusOf(saveError) !== 409) {
		return { action: "save", error: saveError };
	}
	if (
		forgetError !== null &&
		problemStatusOf(forgetError) !== 409 &&
		stepUpChallengeOf(forgetError) === undefined
	) {
		return { action: "forget", error: forgetError };
	}
	return undefined;
}
