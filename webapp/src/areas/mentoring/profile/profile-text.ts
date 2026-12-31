import type { FeedbackPreference, LearningGoal, OwnNote } from "@/api/types.gen";

/** One text of the profile. Without `saved`, the person writes a new one. */
export type ProfileText =
	| { kind: "goal"; saved?: LearningGoal }
	| { kind: "preference"; saved?: FeedbackPreference }
	| { kind: "note"; saved?: OwnNote };

/** A text of the profile that the server holds. */
export type SavedText = {
	[K in ProfileText["kind"]]: Required<Extract<ProfileText, { kind: K }>>;
}[ProfileText["kind"]];

export function wordsOf(text: ProfileText) {
	return (text.kind === "note" ? text.saved?.text : text.saved?.words) ?? "";
}
