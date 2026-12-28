import { GitPullRequestIcon, RepoIcon } from "@primer/octicons-react";
import {
	CircleDotIcon,
	FileCode2Icon,
	FileTextIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
	PresentationIcon,
} from "lucide-react";
import type { ComponentType } from "react";

import { z } from "zod";
import type { ItemRef, WorkOption } from "@/api/types.gen";
import { capitalise, hasText } from "@/lib/text";
import { getProviderTerms, toScmProviderType } from "./provider/provider-terms";

/** Wide enough for both icon sets in use: lucide and the provider registry's octicons. */
export type ItemKindIcon = ComponentType<{
	size?: number;
	className?: string;
	"aria-hidden"?: boolean;
}>;

// Item kinds form an open wire vocabulary; unknown domain kinds need a neutral presentation.
export const ITEM_KIND = {
	pullRequest: "scm.pull_request",
	pullRequestReview: "scm.pull_request_review",
	issue: "scm.issue",
	repository: "scm.repository",
	file: "scm.file",
	thread: "chat.thread",
	document: "docs.document",
	board: "design.board",
} as const;

export type KnownItemKind = (typeof ITEM_KIND)[keyof typeof ITEM_KIND];

export const ITEM_KIND_VALUES = Object.values(ITEM_KIND);

export function itemKindRank(kind: string): number {
	return isKnownItemKind(kind) ? ITEM_KIND_VALUES.indexOf(kind) : ITEM_KIND_VALUES.length;
}

export function isKnownItemKind(kind: string | null | undefined): kind is KnownItemKind {
	return ITEM_KIND_VALUES.some((known) => known === kind);
}

export type ItemProvider = NonNullable<ItemRef["provider"]>;

interface Noun {
	one: string;
	many: string;
}

/**
 * Every kind's noun as it reads mid-sentence. A pull request's is the provider's to decide, so
 * without one it is "pull or merge request" (`docs/contributor/practice-feedback-language.mdx`).
 */
const ITEM_KIND_NOUNS: Partial<Record<KnownItemKind, Noun>> = {
	[ITEM_KIND.issue]: { one: "issue", many: "issues" },
	[ITEM_KIND.repository]: { one: "repository", many: "repositories" },
	[ITEM_KIND.file]: { one: "file", many: "files" },
	[ITEM_KIND.thread]: { one: "thread", many: "threads" },
	[ITEM_KIND.document]: { one: "document", many: "documents" },
	[ITEM_KIND.board]: { one: "board", many: "boards" },
};

/** URL values share the server's ItemKind grammar. A retired kind stays removable. */
export const workKindFilter = z
	.string()
	.max(64)
	.regex(/^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$/u)
	.optional()
	.catch(undefined);

export function workKindChoices(options: readonly WorkOption[], selected?: string) {
	const kinds = new Set(options.map((option) => option.kind));
	if (selected !== undefined) {
		kinds.add(selected);
	}
	return [...kinds];
}

function optionName(
	kind: string,
	provider: ItemProvider | null | undefined,
	options: readonly WorkOption[],
) {
	const matching = options.filter((option) => option.kind === kind);
	if (provider != null) {
		return matching.find((option) => option.provider === provider)?.name;
	}
	return matching.length === 1 ? matching[0]?.name : undefined;
}

/** Work whose kind the reader cannot be told: none on the wire, or one this build has never met. */
const REVIEWED_WORK: Noun = { one: "piece of reviewed work", many: "pieces of reviewed work" };
const OTHER_WORK: Noun = { one: "piece of work", many: "pieces of work" };

function nounOf(
	kind: string | undefined,
	provider: ItemProvider | null | undefined,
	options: readonly WorkOption[],
): Noun {
	if (!hasText(kind)) {
		return REVIEWED_WORK;
	}
	const name = optionName(kind, provider, options);
	if (name !== undefined) {
		return name;
	}
	if (kind === ITEM_KIND.pullRequest || kind === ITEM_KIND.pullRequestReview) {
		const terms = getProviderTerms(toScmProviderType(provider));
		const request = terms.pullRequest.toLowerCase();
		return kind === ITEM_KIND.pullRequest
			? { one: request, many: terms.pullRequests.toLowerCase() }
			: { one: `${request} review`, many: `${request} reviews` };
	}
	return isKnownItemKind(kind) ? (ITEM_KIND_NOUNS[kind] ?? OTHER_WORK) : OTHER_WORK;
}

/**
 * The noun for `count` items of a kind, as it reads mid-sentence: "pull or merge requests", or
 * "merge request" once the provider says GitLab. A kind the server added before this build learned
 * it reads as "piece of work", never as its wire id.
 */
export function itemKindNoun(
	kind: string | undefined,
	count: number,
	provider?: ItemProvider | null,
	options: readonly WorkOption[] = [],
): string {
	const noun = nounOf(kind, provider, options);
	return count === 1 ? noun.one : noun.many;
}

/** A document review returns results without composing feedback. */
export function supportsPracticeFeedback(kind: string): boolean {
	return kind !== ITEM_KIND.document;
}

/**
 * The same noun where it opens a heading, a filter option or a caption: "Pull request", "Merge
 * requests". A kind the reader cannot be told is "Reviewed work" or "Other work", in either number.
 */
export function itemKindLabel(
	kind: string | undefined,
	count = 1,
	provider?: ItemProvider | null,
	options: readonly WorkOption[] = [],
): string {
	if (!hasText(kind)) {
		return "Reviewed work";
	}
	if (!isKnownItemKind(kind) && !optionName(kind, provider, options)) {
		return "Other work";
	}
	return capitalise(itemKindNoun(kind, count, provider, options));
}

/**
 * The kinds whose label names the item only after its noun: the provider's number for a pull
 * request or issue, a repository's full name, a file's path.
 */
const LABELLED_KINDS: ReadonlySet<string> = new Set([
	ITEM_KIND.pullRequest,
	ITEM_KIND.issue,
	ITEM_KIND.repository,
	ITEM_KIND.file,
]);

/**
 * What the item is, in words: "Pull request #1423", "Merge request !1423", "File src/app.ts". A kind
 * whose label is not an identifier — a document's title, a channel — is named by its kind alone,
 * since wherever this is shown the title is already beside it.
 */
export function itemName(
	item: Pick<ItemRef, "kind" | "provider" | "label">,
	options: readonly WorkOption[] = [],
): string {
	const noun = itemKindLabel(item.kind, 1, item.provider, options);
	return LABELLED_KINDS.has(item.kind) && hasText(item.label) ? `${noun} ${item.label}` : noun;
}

const ITEM_KIND_ICONS: Record<KnownItemKind, ItemKindIcon> = {
	[ITEM_KIND.pullRequest]: GitPullRequestIcon,
	[ITEM_KIND.pullRequestReview]: MessageSquareTextIcon,
	[ITEM_KIND.issue]: CircleDotIcon,
	[ITEM_KIND.repository]: RepoIcon,
	[ITEM_KIND.file]: FileCode2Icon,
	[ITEM_KIND.thread]: MessagesSquareIcon,
	[ITEM_KIND.document]: FileTextIcon,
	[ITEM_KIND.board]: PresentationIcon,
};

/** Unknown kinds get a neutral icon; they must not borrow another kind's meaning. */
export function itemKindIcon(kind: string | undefined): ItemKindIcon {
	return hasText(kind) && isKnownItemKind(kind) ? ITEM_KIND_ICONS[kind] : FileTextIcon;
}

/** The current destinations that support writing a copy of practice feedback. */
export function workFeedbackDestinationNote(
	item: Pick<ItemRef, "kind" | "provider">,
): string | undefined {
	if (item.kind === ITEM_KIND.document && item.provider === "OUTLINE") {
		return "Hephaestus does not post feedback in Outline.";
	}
	if (item.kind === ITEM_KIND.thread && item.provider === "SLACK") {
		return "Hephaestus does not post practice feedback in this conversation.";
	}
	if (item.kind === ITEM_KIND.issue) {
		return "Hephaestus does not post practice feedback on issues.";
	}
	if (item.kind === ITEM_KIND.board) {
		return "Open feedback in the Figma plugin.";
	}
	return undefined;
}

export function supportsRepositoryReviews(provider: ItemProvider) {
	return provider === "GITHUB" || provider === "GITLAB";
}

/** Source revisions that can be named on a review without treating a content digest as a version. */
export function reviewedWorkVersion(
	item: Pick<ItemRef, "kind">,
	version: string | null | undefined,
): string | undefined {
	if (!hasText(version) || !CODE_VERSION_KINDS.has(item.kind)) {
		return;
	}
	return /^[0-9a-f]{12,}$/iu.test(version) ? version.slice(0, 7) : version;
}

const CODE_VERSION_KINDS: ReadonlySet<string> = new Set([
	ITEM_KIND.pullRequest,
	ITEM_KIND.pullRequestReview,
	ITEM_KIND.repository,
	ITEM_KIND.file,
]);
