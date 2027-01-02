import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";

/** The levels over the profile: an entry of Learning by its key, and the questions that count for no competency. */
export const PROFILE_LEVEL_KINDS = ["learning", "questions"] as const;

export type ProfileLevelKind = (typeof PROFILE_LEVEL_KINDS)[number];

export const learningLevel = (key: string): DetailStackEntry<ProfileLevelKind> => ({
	kind: "learning",
	id: key,
});

/** There is one list of them, so the id names the list and not a row. */
export const OTHER_QUESTIONS_LEVEL: DetailStackEntry<ProfileLevelKind> = {
	kind: "questions",
	id: "other",
};
