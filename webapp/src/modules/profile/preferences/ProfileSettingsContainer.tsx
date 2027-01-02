import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { lazy, type ReactNode, useState } from "react";

import { getProfileOptions, getProfileQueryKey } from "@/api/@tanstack/react-query.gen";
import {
	addOwnNote,
	removeFeedbackPreference,
	removeOwnNote,
	saveFeedbackPreference,
	saveOwnNote,
} from "@/api/sdk.gen";
import type { Profile } from "@/api/types.gen";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { readRetry } from "@/lib/panel-state";
import {
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
	type StepUpRequest,
} from "@/lib/problem-detail";

import { type ProfileText, type SavedText, wordsOf } from "./profile-text";
import { ProfileSettings, type ProfileState } from "./ProfileSettings";

const TextDialog = lazy(async () => {
	const { TextDialog: Dialog } = await import("@/components/patterns/forms/TextDialog");
	return { default: Dialog };
});

const COPY = {
	preference: {
		add: "Say how you want feedback",
		edit: "Edit how you want feedback",
		label: "How do you want feedback?",
		placeholder: "For example: ask me a question before you give me the answer.",
	},
	note: {
		add: "Write about yourself",
		edit: "Edit what you wrote about yourself",
		label: "What should Hephaestus know about you?",
		placeholder: "For example: I am new to this language, but I know databases well.",
	},
} satisfies Record<ProfileText["kind"], object>;

const REMOVAL = {
	preference: "Delete this preference?",
	note: "Delete your note?",
} satisfies Record<ProfileText["kind"], string>;

/** What a person tells Hephaestus about themselves, with its dialogs. */
export function ProfileSettingsContainer({
	confirmAccess,
}: {
	confirmAccess: (request: StepUpRequest) => ReactNode;
}) {
	const queryClient = useQueryClient();
	const profileQuery = useQuery(getProfileOptions());
	const [writing, setWriting] = useState<ProfileText>();
	const [removing, setRemoving] = useState<SavedText | null>(null);
	const [challenge, setChallenge] = useState<StepUpChallenge>();

	const show = (profile: Profile) => {
		queryClient.setQueryData(getProfileQueryKey(), profile);
	};
	const reload = async () => queryClient.query({ ...getProfileOptions(), staleTime: 0 });
	const write = useMutation({
		mutationFn: writeText,
		onSuccess: (profile) => {
			show(profile);
			setWriting(undefined);
		},
		// The dialog keeps the person's words, and shows what is saved now.
		onError: async (error, { text }) => {
			if (problemStatusOf(error) === 409) {
				setWriting(savedNow(text, await reload()));
			}
		},
	});
	const change = useMutation({
		mutationFn: removeText,
		onSuccess: show,
		onError: async (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
			} else if (problemStatusOf(error) === 409) {
				await reload();
			}
		},
	});
	const open = (text: ProfileText | undefined) => {
		write.reset();
		change.reset();
		setWriting(text);
	};

	let state: ProfileState;
	if (profileQuery.isPending) {
		state = { status: "loading" };
	} else if (profileQuery.isError) {
		state = { status: "error", error: profileQuery.error, ...readRetry(profileQuery) };
	} else {
		state = {
			status: "ready",
			profile: profileQuery.data,
			pendingId: change.isPending ? change.variables.saved.id : undefined,
			failed: stepUpChallengeOf(change.error) === undefined ? change.error : null,
		};
	}

	return (
		<>
			<ProfileSettings state={state} onWrite={open} onRemove={setRemoving} />
			<LoadOnOpen open={writing !== undefined}>
				<TextDialog
					text={writing && shownText(writing)}
					pending={write.isPending}
					error={write.error}
					onSave={(words) => {
						if (writing !== undefined) {
							write.mutate({ text: writing, words });
						}
					}}
					onClose={() => open(undefined)}
				/>
			</LoadOnOpen>
			<ConfirmDialog
				subject={removing}
				title={(text) => REMOVAL[text.kind]}
				description="Hephaestus no longer uses it. What Hephaestus already said to you stays in your conversations. You cannot undo this."
				details={(text) => <p className="text-sm whitespace-pre-wrap">{wordsOf(text)}</p>}
				confirmLabel="Delete"
				onConfirm={change.mutate}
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

/** Without a saved text it adds one. */
async function writeText({ text, words }: { text: ProfileText; words: string }) {
	if (text.kind === "preference") {
		const { onKind, onId } = text.saved ?? {};
		return profileFrom(
			saveFeedbackPreference({ body: { onKind, onId, words }, throwOnError: true }),
		);
	}
	if (text.saved === undefined) {
		return profileFrom(addOwnNote({ body: { text: words }, throwOnError: true }));
	}
	const { id, revision } = text.saved;
	return profileFrom(
		saveOwnNote({ path: { id }, body: { revision, text: words }, throwOnError: true }),
	);
}

async function removeText({ kind, saved }: SavedText) {
	const path = { id: saved.id };
	return profileFrom(
		kind === "preference"
			? removeFeedbackPreference({ path, throwOnError: true })
			: removeOwnNote({ path, query: { revision: saved.revision }, throwOnError: true }),
	);
}

async function profileFrom(answer: Promise<{ data: Profile }>) {
	const { data } = await answer;
	return data;
}

/** The same text as it is saved now. Without `saved`, somebody deleted it. */
function savedNow(text: ProfileText, profile: Profile): ProfileText {
	return text.kind === "note" ? { kind: "note", saved: profile.note ?? undefined } : text;
}

function shownText(text: ProfileText) {
	const { add, edit, ...copy } = COPY[text.kind];
	return {
		...copy,
		title: text.saved === undefined ? add : edit,
		description: "Hephaestus reads this when it talks with you, in each of your workspaces.",
		saved: wordsOf(text),
	};
}
