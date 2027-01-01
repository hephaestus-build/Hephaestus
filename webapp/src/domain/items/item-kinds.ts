import { z } from "zod";
import type { WorkNoun } from "@/api/types.gen";

import { andList, capitalise, hasText } from "@/lib/text";
import type { WorkOption } from "./work-options";

// Item kinds form an open wire vocabulary; unknown domain kinds need a neutral presentation.
export const ITEM_KIND = {
	pullRequest: "github.pull_request",
	mergeRequest: "gitlab.merge_request",
	workItem: "gitlab.work_item",
	project: "gitlab.project",
	approval: "gitlab.approval",
	pullRequestReview: "github.pull_request_review",
	issue: "github.issue",
	repository: "github.repository",
	file: "scm.file",
	thread: "slack.thread",
	document: "outline.document",
	board: "design.board",
	designFile: "figma.file",
} as const;

export type KnownItemKind = (typeof ITEM_KIND)[keyof typeof ITEM_KIND];

export const ITEM_KIND_VALUES = Object.values(ITEM_KIND);

export function itemKindRank(kind: string): number {
	return isKnownItemKind(kind) ? ITEM_KIND_VALUES.indexOf(kind) : ITEM_KIND_VALUES.length;
}

export function isKnownItemKind(kind: string | null | undefined): kind is KnownItemKind {
	return ITEM_KIND_VALUES.some((known) => known === kind);
}

/** URL values share the server's ItemKind grammar. A retired kind stays removable. */
export const workKindFilter = z
	.string()
	.max(64)
	.regex(/^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$/u)
	.optional()
	.catch(undefined);

/** A practice uses a common name, or the registered name of a custom kind. */
export const practiceKindFilter = z
	.string()
	.max(64)
	.regex(/^[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)?$/u)
	.optional()
	.catch(undefined);

export function workKindChoices(options: readonly WorkOption[], selected?: string) {
	const kinds = new Set(options.map((option) => option.kind));
	if (selected !== undefined) {
		kinds.add(selected);
	}
	return [...kinds];
}

const neutral = {
	[ITEM_KIND.mergeRequest]: { one: "merge request", many: "merge requests" },
	[ITEM_KIND.workItem]: { one: "work item", many: "work items" },
	[ITEM_KIND.project]: { one: "project", many: "projects" },
	[ITEM_KIND.approval]: { one: "approval", many: "approvals" },
	[ITEM_KIND.pullRequest]: { one: "code change", many: "code changes" },
	[ITEM_KIND.pullRequestReview]: { one: "review", many: "reviews" },
	[ITEM_KIND.repository]: { one: "codebase", many: "codebases" },
	[ITEM_KIND.issue]: { one: "issue", many: "issues" },
	[ITEM_KIND.file]: { one: "file", many: "files" },
	[ITEM_KIND.thread]: { one: "thread", many: "threads" },
	[ITEM_KIND.board]: { one: "board", many: "boards" },
	[ITEM_KIND.designFile]: { one: "design file", many: "design files" },
	[ITEM_KIND.document]: { one: "document", many: "documents" },
} satisfies Record<KnownItemKind, WorkNoun>;

const practiceKinds = new Map<string, WorkNoun>([
	["change", neutral[ITEM_KIND.pullRequest]],
	["issue", neutral[ITEM_KIND.issue]],
	["review", neutral[ITEM_KIND.pullRequestReview]],
	["conversation", { one: "conversation", many: "conversations" }],
	["document", neutral[ITEM_KIND.document]],
	["design", { one: "design", many: "designs" }],
]);

function nounOf(kind: string, options: readonly WorkOption[]) {
	const matching = options.filter((option) => option.kind === kind || option.practiceKind === kind);
	if (matching.length > 0) {
		const noun = workNames(matching.map(({ name }) => ({ key: kind, name })));
		if (noun.one !== "work") {
			return noun;
		}
	}
	return isKnownItemKind(kind) ? neutral[kind] : practiceKinds.get(kind);
}

/** Generic totals use the vocabulary of all contributing options. Rows carry their own noun. */
export function itemKindNoun(
	kind: string | undefined,
	count: number,
	options: readonly WorkOption[] = [],
) {
	if (!hasText(kind)) {
		return count === 1 ? "piece of reviewed work" : "pieces of reviewed work";
	}
	const noun = nounOf(kind, options);
	if (!noun) {
		return count === 1 ? "piece of work" : "pieces of work";
	}
	return count === 1 ? noun.one : noun.many;
}

/** A filter covers all its options. A count cannot say which of them contributed. */
export function workKindFilterLabel(kind: string, options: readonly WorkOption[]) {
	const names = new Set(
		options
			.filter((option) => option.kind === kind || option.practiceKind === kind)
			.map((option) => option.name.many)
			.filter(hasText),
	);
	return names.size > 0 ? capitalise(andList.format(names)) : itemKindLabel(kind, 2);
}

export function itemKindLabel(
	kind: string | undefined,
	count = 1,
	options: readonly WorkOption[] = [],
) {
	if (!hasText(kind)) {
		return "Reviewed work";
	}
	const noun = nounOf(kind, options);
	return noun ? capitalise(count === 1 ? noun.one : noun.many) : "Other work";
}
export function collective(kind?: string): WorkNoun {
	if (kind === "review" || kind === ITEM_KIND.pullRequestReview) {
		return { one: "review", many: "reviews" };
	}
	return { one: "work", many: "work" };
}

/** Use the population of the measure, never the first page of results. */
export function workNames(kinds: readonly { key: string; name: WorkNoun }[]): WorkNoun {
	const first = kinds[0];
	if (!first || kinds.some((kind) => kind.key !== first.key)) {
		return collective();
	}
	if (kinds.every(({ name }) => name.one === first.name.one && name.many === first.name.many)) {
		return first.name;
	}
	return collective(first.key);
}
