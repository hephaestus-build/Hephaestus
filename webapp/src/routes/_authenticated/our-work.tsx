import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { lazy, useState } from "react";

import { getMentorProfileOptions, getMentorProfileQueryKey } from "@/api/@tanstack/react-query.gen";
import {
	addLearningGoal,
	addOwnNote,
	removeFeedbackPreference,
	removeLearningGoal,
	removeOwnNote,
	saveFeedbackPreference,
	saveLearningGoal,
	saveOwnNote,
} from "@/api/sdk.gen";
import type { LearningGoal, MentorProfile } from "@/api/types.gen";
import {
	MentorProfileSettings,
	type MentorProfileState,
} from "@/areas/mentoring/profile/MentorProfileSettings";
import { type ProfileText, type SavedText, wordsOf } from "@/areas/mentoring/profile/profile-text";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { problemStatusOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import type { Route as RootRoute } from "@/routes/__root";

const ProfileTextDialog = lazy(async () => {
	const { ProfileTextDialog: Dialog } = await import("@/areas/mentoring/profile/ProfileTextDialog");
	return { default: Dialog };
});

export const Route = createFileRoute("/_authenticated/our-work")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead(PAGE_LABELS["personal-goal"]),
	component: GoalsPage,
});

const REMOVAL = {
	goal: "Delete this learning goal?",
	preference: "Delete this preference?",
	note: "Delete your note?",
} satisfies Record<ProfileText["kind"], string>;

function GoalsPage() {
	const queryClient = useQueryClient();
	const profileQuery = useQuery(getMentorProfileOptions());
	const [writing, setWriting] = useState<ProfileText>();
	const [removing, setRemoving] = useState<SavedText | null>(null);
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	const show = (profile: MentorProfile) => {
		queryClient.setQueryData(getMentorProfileQueryKey(), profile);
	};
	const reload = async () => queryClient.query({ ...getMentorProfileOptions(), staleTime: 0 });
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
		mutationFn: applyChange,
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

	let state: MentorProfileState;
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
		<PageLayout>
			<PageHeader title="Goals and preferences" />
			<MentorProfileSettings
				state={state}
				onWrite={open}
				onRemove={setRemoving}
				onGoalState={(saved, next) => change.mutate({ kind: "goal", saved, next })}
			/>
			<LoadOnOpen open={writing !== undefined}>
				<ProfileTextDialog
					text={writing}
					pending={write.isPending}
					error={write.error}
					onSave={(text, words) => write.mutate({ text, words })}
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
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(opened) => {
					if (!opened) {
						setChallenge(undefined);
						change.reset();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</PageLayout>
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
		return profileFrom(
			text.kind === "goal"
				? addLearningGoal({ body: { words }, throwOnError: true })
				: addOwnNote({ body: { text: words }, throwOnError: true }),
		);
	}
	const { id, revision } = text.saved;
	return profileFrom(
		text.kind === "goal"
			? saveLearningGoal({
					path: { id },
					body: { revision, words, state: text.saved.state },
					throwOnError: true,
				})
			: saveOwnNote({ path: { id }, body: { revision, text: words }, throwOnError: true }),
	);
}

/** Gives a goal its `next` state. Without one, it deletes the text. */
async function applyChange(text: SavedText & { next?: LearningGoal["state"] }) {
	const path = { id: text.saved.id };
	if (text.kind === "preference") {
		return profileFrom(removeFeedbackPreference({ path, throwOnError: true }));
	}
	const { revision } = text.saved;
	if (text.kind === "goal" && text.next !== undefined) {
		const body = { revision, words: text.saved.words, state: text.next };
		return profileFrom(saveLearningGoal({ path, body, throwOnError: true }));
	}
	const removal = { path, query: { revision }, throwOnError: true } as const;
	return profileFrom(text.kind === "goal" ? removeLearningGoal(removal) : removeOwnNote(removal));
}

async function profileFrom(answer: Promise<{ data: MentorProfile }>) {
	const { data } = await answer;
	return data;
}

/** The same text as it is saved now. Without `saved`, somebody deleted it. */
function savedNow(text: ProfileText, profile: MentorProfile): ProfileText {
	if (text.kind === "goal") {
		return { kind: "goal", saved: profile.goals.find((goal) => goal.id === text.saved?.id) };
	}
	return text.kind === "note" ? { kind: "note", saved: profile.note ?? undefined } : text;
}
