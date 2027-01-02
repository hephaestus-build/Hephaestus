import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { lazy, type ReactNode, useState } from "react";

import { listGoalsOptions, listGoalsQueryKey } from "@/api/@tanstack/react-query.gen";
import { addGoal, addWorkspaceGoal, listGoals, removeGoal, saveGoal } from "@/api/sdk.gen";
import type { Goal } from "@/api/types.gen";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { panelState } from "@/lib/panel-state";
import {
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
	type StepUpRequest,
} from "@/lib/problem-detail";
import { queryOperationId } from "@/lib/query-operation-id";
import { toast } from "@/lib/toast";

import { goalLabel, type GoalWorkspace } from "./goal-words";
import { type GoalChange, GoalsSection } from "./GoalsSection";

const TextDialog = lazy(async () => {
	const { TextDialog: Dialog } = await import("@/components/patterns/forms/TextDialog");
	return { default: Dialog };
});

export interface GoalsContainerProps {
	/** Where a new goal counts. Without one, the person wrote it before they joined a workspace. */
	workspace: GoalWorkspace | undefined;
	/** The page does not know the workspace yet. */
	workspaceLoading: boolean;
	confirmAccess: (request: StepUpRequest) => ReactNode;
}

/** The goals of a person with their dialogs. */
export function GoalsContainer({
	workspace,
	workspaceLoading,
	confirmAccess,
}: GoalsContainerProps) {
	const queryClient = useQueryClient();
	const goals = useQuery(listGoalsOptions());
	const [writing, setWriting] = useState<{ goal?: Goal }>();
	const [removing, setRemoving] = useState<Goal | null>(null);
	const [challenge, setChallenge] = useState<StepUpChallenge>();

	const show = (saved: Goal[]) => {
		queryClient.setQueryData(listGoalsQueryKey(), saved);
	};
	/** A goal can count in several workspaces, so each list of a workspace reads again after a write or a refusal. */
	const refreshWorkspaces = () => {
		void queryClient.invalidateQueries({
			predicate: ({ queryKey }) => queryOperationId(queryKey) === "listWorkspaceGoals",
		});
	};
	const reload = async () => queryClient.query({ ...listGoalsOptions(), staleTime: 0 });
	const write = useMutation({
		mutationFn: async ({ goal, words }: { goal?: Goal; words: string }) =>
			goal === undefined ? add(words, workspace) : save(goal, { words }),
		onSuccess: (saved) => {
			show(saved);
			setWriting(undefined);
		},
		// The dialog keeps the person's words, and shows what is saved now. Without a goal, somebody deleted it.
		onError: async (error, { goal }) => {
			if (problemStatusOf(error) === 409) {
				const saved = await reload();
				setWriting({ goal: saved.find(({ id }) => id === goal?.id) });
			}
		},
		onSettled: refreshWorkspaces,
	});
	const change = useMutation({
		/** Without a change, it deletes the goal. */
		mutationFn: async ({ goal, next }: { goal: Goal; next?: GoalChange }) =>
			next === undefined ? remove(goal) : save(goal, next),
		onSuccess: (saved, { next }) => {
			show(saved);
			toast.success(next === undefined ? "Goal deleted" : "Goal saved");
		},
		onError: async (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
			} else if (problemStatusOf(error) === 409) {
				await reload();
			}
		},
		onSettled: refreshWorkspaces,
	});
	const open = (next: { goal?: Goal } | undefined) => {
		write.reset();
		change.reset();
		setWriting(next);
	};

	return (
		<>
			<GoalsSection
				state={
					workspaceLoading
						? { status: "loading" }
						: panelState(goals, (saved) => ({
								status: "ready",
								goals: saved,
								pending: change.isPending
									? { id: change.variables.goal.id, change: change.variables.next }
									: undefined,
								failed: stepUpChallengeOf(change.error) === undefined ? change.error : null,
							}))
				}
				onWrite={(goal) => open({ goal })}
				onRemove={setRemoving}
				onChange={(goal, next) => change.mutate({ goal, next })}
			/>
			<LoadOnOpen open={writing !== undefined}>
				<TextDialog
					text={writing && shownText(writing.goal, workspace)}
					pending={write.isPending}
					error={write.error}
					onSave={(words) => write.mutate({ goal: writing?.goal, words })}
					onClose={() => open(undefined)}
				/>
			</LoadOnOpen>
			<ConfirmDialog
				subject={removing}
				title={() => "Delete this goal?"}
				description="Hephaestus no longer uses it. What Hephaestus already said to you stays in your conversations. You cannot undo this."
				details={(goal) => <p className="text-sm whitespace-pre-wrap">{goalLabel(goal)}</p>}
				confirmLabel="Delete"
				onConfirm={(goal) => change.mutate({ goal })}
				onClose={() => setRemoving(null)}
			/>
			{confirmAccess({
				challenge,
				onClose: () => {
					setChallenge(undefined);
					change.reset();
				},
			})}
		</>
	);
}

/** Each write answers with the goals. In a workspace those are only its own, so the page reads all of them again. */
async function add(words: string, workspace: GoalWorkspace | undefined) {
	if (workspace === undefined) {
		const { data } = await addGoal({ body: { words }, throwOnError: true });
		return data;
	}
	await addWorkspaceGoal({
		path: { workspaceSlug: workspace.slug },
		body: { words },
		throwOnError: true,
	});
	const { data } = await listGoals({ throwOnError: true });
	return data;
}

async function save({ id, revision, state }: Goal, change: GoalChange & { words?: string }) {
	const { data } = await saveGoal({
		path: { id },
		body: { revision, state, ...change },
		throwOnError: true,
	});
	return data;
}

async function remove({ id, revision }: Goal) {
	const { data } = await removeGoal({ path: { id }, query: { revision }, throwOnError: true });
	return data;
}

function shownText(goal: Goal | undefined, workspace: GoalWorkspace | undefined) {
	return {
		title: goal === undefined ? "Add a goal" : "Edit your goal",
		description: goal === undefined ? whereNew(workspace) : "Only you and Hephaestus read it.",
		label: "What do you want to reach?",
		placeholder: "For example: write review comments that say why.",
		saved: goal?.words ?? "",
	};
}

function whereNew(workspace: GoalWorkspace | undefined) {
	return workspace === undefined
		? "No workspace uses it until you choose All workspaces in its row."
		: `Hephaestus uses it in ${workspace.name}. To use it everywhere, choose All workspaces in its row.`;
}
