/**
 * The kinds of work in the common words, which every integration maps to its own. This is the only list of what an item
 * is made of, who acts on it and what happens to it.
 */
export const itemKinds = {
	pull_request: {
		parts: [
			"text",
			"comment",
			"thread",
			"review",
			"commit",
			"changed_file",
			"file",
			"attachment",
			"ci_job",
		],
		roles: [
			"author",
			"assignee",
			"requested_reviewer",
			"reviewer",
			"approver",
			"merged_by",
			"closed_by",
		],
		events: [
			"opened",
			"ready_for_review",
			"edited",
			"new_version",
			"review_submitted",
			"ci_completed",
			"merged",
			"closed",
		],
	},
	issue: {
		parts: ["text", "comment", "thread", "attachment"],
		roles: ["author", "assignee", "closed_by"],
		events: ["opened", "new_version", "closed"],
	},
	thread: {
		parts: ["comment", "attachment"],
		roles: ["author", "participant"],
		events: ["settled"],
	},
	document: {
		parts: ["text", "comment", "revision", "attachment"],
		roles: ["author", "editor"],
		events: ["published", "new_version", "archived"],
	},
	design: {
		parts: ["frame", "comment", "revision"],
		roles: ["author"],
		events: ["new_version"],
	},
} as const;
export type ItemKind = keyof typeof itemKinds;
export type ItemEvent = (typeof itemKinds)[ItemKind]["events"][number];
/** One thing inside an item. A question can be about each part of one type. */
export type SubjectType = (typeof itemKinds)[ItemKind]["parts"][number];
/** A field and an event of an item can prove an answer, but no question is about one. */
export type PartType = SubjectType | "field" | "event";
/** The roles of a part itself. A part without roles was made by nobody in particular, so its item names the person. */
export const partRoles: Partial<Record<SubjectType, readonly string[]>> = {
	comment: ["author"],
	thread: ["author"],
	review: ["author"],
	commit: ["author", "co_author", "committer"],
	revision: ["author"],
	attachment: ["author"],
};
