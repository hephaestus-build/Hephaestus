import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { lazy, useState } from "react";

import {
	listGoalsQueryKey,
	listWorkspaceGoalsOptions,
	listWorkspaceGoalsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { addWorkspaceGoal, saveWorkspaceGoal } from "@/api/sdk.gen";
import type {
	AddGoalRequest,
	Goal,
	GoalState,
	LearningOutcome,
	SaveGoalRequest,
} from "@/api/types.gen";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import type { WrittenText } from "@/components/patterns/forms/TextDialog";
import { combinePanelStates, type PanelState, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import {
	type FocusChoice,
	type FocusItem,
	type FocusOutcome,
	InFocus,
	type InFocusProps,
} from "./InFocus";

const TextDialog = lazy(async () => {
	const { TextDialog: Dialog } = await import("@/components/patterns/forms/TextDialog");
	return { default: Dialog };
});

export interface InFocusContainerProps extends Pick<
	InFocusProps,
	"entryLink" | "goalsLink" | "questions" | "tryNext"
> {
	workspaceSlug: string;
	/** The competencies and learning outcomes of the workspace, as Learning reads them. */
	learning: PanelState<{ outcomes: readonly LearningOutcome[] }>;
}

/** The goal that the dialog is about. Without `goal`, the words start a new one. */
interface Writing {
	goal?: Goal;
	outcome?: { key: string; name: string };
}

/** The goals of the reader that count in this workspace, with what the reader does about them. */
export function InFocusContainer({ workspaceSlug, learning, ...links }: InFocusContainerProps) {
	const path = { workspaceSlug };
	const queryClient = useQueryClient();
	const goals = useQuery(listWorkspaceGoalsOptions({ path }));
	const outcomes = learning.status === "ready" ? learning.outcomes : [];
	const [writing, setWriting] = useState<Writing>();

	const active = (goals.data ?? []).filter(({ state }) => state === "ACTIVE");
	const goalOf = (id: string) => active.find((goal) => goal.id === id);

	const show = (saved: Goal[]) => {
		queryClient.setQueryData(listWorkspaceGoalsQueryKey({ path }), saved);
		// The page of the account lists the goals of every workspace.
		void queryClient.invalidateQueries({ queryKey: listGoalsQueryKey() });
	};
	const reload = async () =>
		queryClient.query({ ...listWorkspaceGoalsOptions({ path }), staleTime: 0 });
	/** The section shows what the server has before it says that the change was refused. */
	const refused = (title: string) => async (error: unknown) => {
		await queryClient.invalidateQueries({ queryKey: listWorkspaceGoalsQueryKey({ path }) });
		toast.error(title, { description: problemDetailOf(error) });
	};
	const add = async (body: AddGoalRequest) => {
		const { data } = await addWorkspaceGoal({ path, body, throwOnError: true });
		return data;
	};
	const save = async ({ id, revision, state }: Goal, change: Partial<SaveGoalRequest>) => {
		const { data } = await saveWorkspaceGoal({
			path: { ...path, id },
			body: { revision, state, ...change },
			throwOnError: true,
		});
		return data;
	};

	const choose = useMutation({
		mutationFn: async (outcome: string) => add({ outcome }),
		onSuccess: show,
		onError: refused("We could not add this to your focus"),
	});
	const write = useMutation({
		mutationFn: async ({ goal, outcome, words }: Writing & { words: string }) =>
			goal === undefined ? add({ words, outcome: outcome?.key }) : save(goal, { words }),
		onSuccess: (saved) => {
			show(saved);
			setWriting(undefined);
		},
		// The dialog keeps the reader's words, and shows what is saved now. Without a goal, somebody deleted it.
		onError: async (error, { goal, outcome }) => {
			if (problemStatusOf(error) === 409) {
				const saved = await reload();
				setWriting({ outcome, goal: saved.find(({ id }) => id === goal?.id) });
			}
		},
	});
	const change = useMutation({
		mutationFn: async ({ goal, state }: { goal: Goal; state: GoalState }) => save(goal, { state }),
		onSuccess: (saved, { goal, state }) => {
			show(saved);
			const changed = saved.find(({ id }) => id === goal.id);
			if (state !== "ACTIVE" && changed !== undefined) {
				toast.success(state === "REACHED" ? "Goal reached" : "Removed from focus", {
					action: {
						label: "Undo",
						onAction: () => change.mutate({ goal: changed, state: "ACTIVE" }),
					},
				});
			}
		},
		onError: refused("We could not change what you have in focus"),
	});
	const open = (next: Writing | undefined) => {
		write.reset();
		setWriting(next);
	};
	const end = (item: FocusItem, state: GoalState) => {
		const goal = goalOf(item.id);
		if (goal !== undefined) {
			change.mutate({ goal, state });
		}
	};

	let pending: InFocusProps["pending"];
	if (change.isPending) {
		pending = { id: change.variables.goal.id };
	} else if (write.isPending && write.variables.goal !== undefined) {
		pending = { id: write.variables.goal.id };
	} else if (choose.isPending || write.isPending) {
		pending = "adding";
	}

	return (
		<>
			<InFocus
				{...links}
				state={combinePanelStates([queryLoadState(goals), learning])}
				items={active.map((goal) => focusItem(goal, outcomes))}
				choices={focusChoices(outcomes, active)}
				pending={pending}
				onChoose={(outcome) => choose.mutate(outcome)}
				onWriteGoal={(item) => open({ goal: item && goalOf(item.id), outcome: item?.outcome })}
				onReached={(item) => end(item, "REACHED")}
				onRemove={(item) => end(item, "ENDED")}
			/>
			<LoadOnOpen open={writing !== undefined}>
				<TextDialog
					text={writing && shownText(writing)}
					pending={write.isPending}
					error={write.error}
					onSave={(words) => write.mutate({ ...writing, words })}
					onClose={() => open(undefined)}
				/>
			</LoadOnOpen>
		</>
	);
}

/** An outcome that is no longer in use keeps its name, and has no place under a competency. */
function focusItem(goal: Goal, outcomes: readonly LearningOutcome[]): FocusItem {
	const { id, startedBy, outcome, words } = goal;
	if (outcome === undefined) {
		return { id, startedBy, words: words ?? goal.outcomeChosenAs ?? "" };
	}
	const known = outcomes.find(({ key }) => key === outcome.key);
	const named: FocusOutcome = {
		key: outcome.key,
		name: outcome.name,
		type: outcome.type === "COMPETENCY" ? "COMPETENCY" : "LEARNING_OUTCOME",
		icon: known?.icon ?? null,
		color: known?.color ?? null,
		partOf: known?.helpsWith.map(({ name }) => name) ?? [],
	};
	return { id, startedBy, outcome: named, words };
}

/** Each competency with the learning outcomes that help with it, in the order of the workspace. */
function focusChoices(
	outcomes: readonly LearningOutcome[],
	active: readonly Goal[],
): FocusChoice[] {
	const chosen = new Set(active.map(({ outcome }) => outcome?.key));
	return outcomes
		.filter(({ type }) => type === "COMPETENCY")
		.map(({ key, name, icon, color, helpedBy }) => ({
			key,
			name,
			icon,
			color,
			inFocus: chosen.has(key),
			outcomes: helpedBy
				.filter(({ type }) => type === "LEARNING_OUTCOME")
				.map((ref) => ({ key: ref.key, name: ref.name, inFocus: chosen.has(ref.key) })),
		}));
}

function shownText({ goal, outcome }: Writing): WrittenText {
	const isNew = goal?.words === undefined;
	return {
		title: isNew ? "Add a goal" : "Edit your goal",
		description: isNew
			? "Only you and Hephaestus read it. Hephaestus uses it in this workspace."
			: "Only you and Hephaestus read it.",
		label:
			outcome === undefined
				? "What do you want to reach?"
				: `What do you want to reach for “${outcome.name}”?`,
		placeholder: "For example: write review comments that say why.",
		saved: goal?.words ?? "",
	};
}
