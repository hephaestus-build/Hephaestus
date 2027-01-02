import { useId } from "react";

import type { Goal } from "@/api/types.gen";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import {
	SettingGroup,
	SettingRow,
	SettingSkeleton,
} from "@/components/patterns/forms/SettingGroup";
import { ChangeFailedAlert } from "@/components/patterns/status/ChangeFailedAlert";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { guidanceFor } from "@/domain/integrations/guidance";
import { entryLabel } from "@/domain/learning/learning-entry";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

import { goalHome, goalLabel } from "./goal-words";

const STATES = [
	{ value: "ACTIVE", label: "Active" },
	{ value: "REACHED", label: "Reached" },
	{ value: "ENDED", label: "Not in use" },
] as const satisfies readonly { value: Goal["state"]; label: string }[];

/** What a person changes in the row of a goal. */
export type GoalChange = Partial<Pick<Goal, "state" | "everywhere">>;

export interface GoalsSectionProps {
	state: PanelState<{
		goals: readonly Goal[];
		/** The change in flight, or a deletion, which has no `change`. */
		pending?: { id: string; change?: GoalChange };
		/** Why the last change in a row, or the last deletion, failed. After a conflict, `goals` are the saved ones. */
		failed: unknown;
	}>;
	/** Opens the dialog for the words of a new goal or of a saved one. */
	onWrite: (goal?: Goal) => void;
	/** Opens the confirmation. */
	onRemove: (goal: Goal) => void;
	onChange: (goal: Goal, change: GoalChange) => void;
}

/** Every goal of a person, with where it counts. */
export function GoalsSection({ state, onWrite, onRemove, onChange }: GoalsSectionProps) {
	const addId = useId();
	const keepFocusOnPage = useFocusOnLeave(addId);
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not show your goals"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const ready = state.status === "ready" ? state : undefined;
	const pending = ready?.pending;
	const busy = pending !== undefined;
	return (
		<SettingGroup
			title="Goals"
			description={`What you want to reach. Hephaestus keeps your active goals in mind when it talks with you, in the workspaces that you choose. ${guidanceFor("goal")}`}
			actions={
				ready && (
					<Button id={addId} variant="outline" size="sm" onClick={() => onWrite()}>
						Add goal
					</Button>
				)
			}
			notice={ready && ready.failed !== null && <ChangeFailedAlert error={ready.failed} />}
			list={ready !== undefined && ready.goals.length > 0}
		>
			{ready === undefined && <SettingSkeleton />}
			{ready?.goals.length === 0 && (
				<p className="text-sm text-muted-foreground">You have no goals.</p>
			)}
			{ready?.goals.map((goal) => (
				<SettingRow
					key={goal.id}
					role="listitem"
					label={<span className="whitespace-pre-wrap">{goalLabel(goal)}</span>}
					description={aboutGoal(goal)}
				>
					<PlaceSelect
						goal={goal}
						busy={busy}
						pending={pending?.id === goal.id && pending.change?.everywhere !== undefined}
						onChange={onChange}
					/>
					<Select
						items={STATES}
						value={goal.state}
						onValueChange={(next) => {
							if (next !== null && next !== goal.state) {
								onChange(goal, { state: next });
							}
						}}
						// A disabled control would lose the focus of the person who just changed it.
						readOnly={busy}
					>
						<SelectTrigger
							pending={pending?.id === goal.id && pending.change?.state !== undefined}
							size="sm"
							className="w-32"
							aria-label={`State of ${goalLabel(goal)}`}
							data-agent-confirm="Changes whether Hephaestus keeps this goal in mind."
						>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="States" />
					</Select>
					<EditDeleteActions
						name={goalLabel(goal)}
						disabled={busy}
						deleteRef={keepFocusOnPage}
						onEdit={() => onWrite(goal)}
						onDelete={() => onRemove(goal)}
					/>
				</SettingRow>
			))}
		</SettingGroup>
	);
}

/** The label of a goal without words is the name of its outcome already. */
function aboutGoal({ words, outcome, startedBy }: Goal) {
	const named = words !== undefined && outcome !== undefined;
	const written = startedBy === "HEPHAESTUS";
	if (!named && !written) {
		return null;
	}
	return (
		<>
			{named && <p>{`${entryLabel({ kind: "OUTCOME", type: outcome.type })}: ${outcome.name}`}</p>}
			{written && <p>Hephaestus wrote this after you agreed.</p>}
		</>
	);
}

/** An outcome belongs to one workspace, so a goal that names one has no choice here. */
function PlaceSelect({
	goal,
	busy,
	pending,
	onChange,
}: { goal: Goal; busy: boolean; pending: boolean } & Pick<GoalsSectionProps, "onChange">) {
	const home = goalHome(goal);
	if (goal.outcome != null) {
		return <span className="text-muted-foreground">{home}</span>;
	}
	return (
		<Select
			items={[
				{ value: "home", label: home },
				{ value: "everywhere", label: "All workspaces" },
			]}
			value={goal.everywhere ? "everywhere" : "home"}
			onValueChange={(next) => {
				const everywhere = next === "everywhere";
				if (next !== null && everywhere !== goal.everywhere) {
					onChange(goal, { everywhere });
				}
			}}
			readOnly={busy}
		>
			<SelectTrigger
				pending={pending}
				size="sm"
				className="w-44"
				aria-label={`Workspaces that use ${goalLabel(goal)}`}
				data-agent-confirm="Changes in which workspaces Hephaestus uses this goal."
			>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label="Workspaces" />
		</Select>
	);
}
