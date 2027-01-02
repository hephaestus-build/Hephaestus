import { type ReactNode, type Ref, useRef } from "react";

import type { FeedbackPreference, Profile } from "@/api/types.gen";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import {
	SettingGroup,
	SettingRow,
	SettingSkeleton,
} from "@/components/patterns/forms/SettingGroup";
import { ChangeFailedAlert } from "@/components/patterns/status/ChangeFailedAlert";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { type ProfileText, type SavedText, wordsOf } from "./profile-text";

export type ProfileState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			profile: Profile;
			/** The ID of the part with a change in flight. */
			pendingId?: string;
			/** Why the last deletion failed. After a conflict, `profile` is the saved one. */
			failed: unknown;
	  };

export interface ProfileSettingsProps {
	state: ProfileState;
	/** Opens the dialog for a new text or a saved one. */
	onWrite: (text: ProfileText) => void;
	/** Opens the confirmation. */
	onRemove: (text: SavedText) => void;
}

/** What a person tells Hephaestus about themselves: how they want feedback, and one note. */
export function ProfileSettings({ state, onWrite, onRemove }: ProfileSettingsProps) {
	const preferencesHeading = useRef<HTMLHeadingElement>(null);
	const noteHeading = useRef<HTMLHeadingElement>(null);
	const leavePreference = useFocusOnLeave(preferencesHeading);
	const leaveNote = useFocusOnLeave(noteHeading);
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not show your preferences"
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
		<div className="space-y-8">
			{ready !== undefined && ready.failed !== null && <ChangeFailedAlert error={ready.failed} />}
			<TextGroup
				title="How you want feedback"
				headingRef={preferencesHeading}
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
						deleteRef={leavePreference}
						{...actions}
					/>
				))}
			/>
			<TextGroup
				title="About you"
				headingRef={noteHeading}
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
									deleteRef={leaveNote}
									{...actions}
								/>,
							])
				}
			/>
		</div>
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
	headingRef: Ref<HTMLHeadingElement>;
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
	/** Keeps the focus in the group after the row leaves. */
	deleteRef: Ref<HTMLButtonElement>;
}

function TextRow({ text, description, pendingId, deleteRef, onWrite, onRemove }: TextRowProps) {
	const label = wordsOf(text);
	const name = text.kind === "note" ? "your note" : label;
	return (
		<SettingRow
			role="listitem"
			label={<span className="whitespace-pre-wrap">{label}</span>}
			description={description}
		>
			<EditDeleteActions
				name={name}
				disabled={pendingId !== undefined}
				deleteRef={deleteRef}
				onEdit={() => onWrite(text)}
				onDelete={() => onRemove(text)}
			/>
		</SettingRow>
	);
}
