import { InfoIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { FeedbackPreference, LearningGoal, Profile } from "@/api/types.gen";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import {
	SettingGroup,
	SettingRow,
	SettingSkeleton,
} from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { guidanceFor } from "@/domain/integrations/guidance";
import { problemStatusOf } from "@/lib/problem-detail";

import { labelOf, type ProfileText, type SavedText } from "./profile-text";

const GOAL_STATES = [
	{ value: "ACTIVE", label: "Active" },
	{ value: "REACHED", label: "Reached" },
	{ value: "ENDED", label: "Not in use" },
] as const satisfies readonly { value: LearningGoal["state"]; label: string }[];

export type ProfileState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			profile: Profile;
			/** The ID of the part with a change in flight. */
			pendingId?: string;
			/** Why the last change of a state, or the last deletion, failed. After a conflict, `profile` is the saved one. */
			failed: unknown;
	  };

export interface ProfileSettingsProps {
	state: ProfileState;
	/** Opens the dialog for a new text or a saved one. */
	onWrite: (text: ProfileText) => void;
	/** Opens the confirmation. */
	onRemove: (text: SavedText) => void;
	onGoalState: (goal: LearningGoal, state: LearningGoal["state"]) => void;
}

/** What a person tells Hephaestus about themselves: learning goals, how they want feedback, and one note. */
export function ProfileSettings({ state, onWrite, onRemove, onGoalState }: ProfileSettingsProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not show your goals and preferences"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const ready = state.status === "ready" ? state : undefined;
	const profile = ready?.profile;
	const actions = { pendingId: ready?.pendingId, onWrite, onRemove };
	const general = profile?.preferences.find((preference) => preference.onKind == null);
	return (
		<div className="max-w-3xl space-y-8">
			{ready !== undefined && ready.failed !== null && <ChangeFailed error={ready.failed} />}
			<TextGroup
				title="Learning goals"
				description={`What you want to get better at. Hephaestus keeps your active goals in mind when it talks with you. ${guidanceFor("goal")}`}
				empty="You have no learning goals."
				add={profile && <Add label="Add goal" onClick={() => onWrite({ kind: "goal" })} />}
				rows={profile?.goals.map((goal) => (
					<TextRow
						key={goal.id}
						text={{ kind: "goal", saved: goal }}
						description={
							goal.startedBy === "HEPHAESTUS"
								? "Hephaestus wrote this after you agreed."
								: undefined
						}
						{...actions}
					>
						<Select
							items={GOAL_STATES}
							value={goal.state}
							onValueChange={(next) => {
								if (next !== null && next !== goal.state) {
									onGoalState(goal, next);
								}
							}}
							disabled={ready?.pendingId !== undefined}
						>
							<SelectTrigger
								size="sm"
								className="w-32"
								aria-label={`State of ${labelOf({ kind: "goal", saved: goal })}`}
								data-agent-confirm="Changes whether Hephaestus keeps this goal in mind."
							>
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="States" />
						</Select>
					</TextRow>
				))}
			/>
			<TextGroup
				title="How you want feedback"
				description="Hephaestus follows this when it writes to you, also in comments that your team reads. Your team does not see these words. It still tells you about a serious problem."
				empty="You have not said how you want feedback."
				add={
					profile &&
					general === undefined && (
						<Add label="Add preference" onClick={() => onWrite({ kind: "preference" })} />
					)
				}
				rows={profile?.preferences.map((preference) => (
					<TextRow
						key={preference.id}
						text={{ kind: "preference", saved: preference }}
						description={scopeOf(preference)}
						{...actions}
					/>
				))}
			/>
			<TextGroup
				title="About you"
				description="One note in your own words, such as what you know well and what is new to you."
				empty="You have not written about yourself."
				add={
					profile &&
					profile.note == null && <Add label="Add note" onClick={() => onWrite({ kind: "note" })} />
				}
				rows={
					profile &&
					(profile.note == null
						? []
						: [
								<TextRow
									key={profile.note.id}
									text={{ kind: "note", saved: profile.note }}
									{...actions}
								/>,
							])
				}
			/>
		</div>
	);
}

function ChangeFailed({ error }: { error: unknown }) {
	if (problemStatusOf(error) !== 409) {
		return <QueryErrorAlert error={error} title="We could not apply your change" />;
	}
	return (
		<Alert variant="warning" urgent>
			<InfoIcon />
			<AlertTitle>This changed elsewhere</AlertTitle>
			<AlertDescription>
				Hephaestus did not apply your change. You now see what is saved. Try again if you still want
				the change.
			</AlertDescription>
		</Alert>
	);
}

/** The wire has the kind of the target and an ID that belongs to one workspace, so no name is known here. */
function scopeOf({ onKind }: FeedbackPreference) {
	if (onKind == null) {
		return "For all feedback.";
	}
	return onKind === "practice" ? "For one practice." : "For one place.";
}

function Add({ label, onClick }: { label: string; onClick: () => void }) {
	return (
		<Button variant="outline" size="sm" onClick={onClick}>
			{label}
		</Button>
	);
}

interface TextGroupProps {
	title: string;
	description: string;
	/** What the group says when it holds no text. */
	empty: string;
	add: ReactNode;
	/** Absent while the profile loads. */
	rows: ReactNode[] | undefined;
}

function TextGroup({ empty, add, rows, ...props }: TextGroupProps) {
	let content: ReactNode = rows;
	if (rows === undefined) {
		content = <SettingSkeleton />;
	} else if (rows.length === 0) {
		content = <p className="text-sm text-muted-foreground">{empty}</p>;
	}
	return (
		<SettingGroup {...props} actions={add} list={rows !== undefined && rows.length > 0}>
			{content}
		</SettingGroup>
	);
}

interface TextRowProps extends Pick<ProfileSettingsProps, "onWrite" | "onRemove"> {
	text: SavedText;
	description?: string;
	pendingId?: string;
	children?: ReactNode;
}

function TextRow({ text, description, pendingId, onWrite, onRemove, children }: TextRowProps) {
	const label = labelOf(text);
	const name = text.kind === "note" ? "your note" : label;
	return (
		<SettingRow
			role="listitem"
			label={<span className="whitespace-pre-wrap">{label}</span>}
			description={description}
		>
			{children}
			<EditDeleteActions
				name={name}
				disabled={pendingId !== undefined}
				onEdit={() => onWrite(text)}
				onDelete={() => onRemove(text)}
			/>
		</SettingRow>
	);
}
