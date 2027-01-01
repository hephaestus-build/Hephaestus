import {
	CircleDotIcon,
	FileDiffIcon,
	FileQuestionIcon,
	FileTextIcon,
	FolderTreeIcon,
	GitPullRequestIcon,
	HistoryIcon,
	Layers2Icon,
	LibraryIcon,
	LinkIcon,
	ListChecksIcon,
	MailCheckIcon,
	MessageSquareCodeIcon,
	MessageSquareIcon,
	MessageSquareQuoteIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
} from "lucide-react";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";

import type { EvidenceCitation } from "@/api/types.gen";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference, type ProviderReference } from "@/lib/item-reference";

/** Code coordinates name source lines; object coordinates belong to serialized context, not the source UI. */
export type EvidenceLocator = "code" | "object";

export interface EvidenceSourceDef extends StatusDef {
	locator: EvidenceLocator;
	/** The artifact on the reviewed item. Linked and workspace sources have their own origins. */
	workKind?: string;
}

/** Evidence can name a shared SCM artifact while the work names its native provider. */
export function evidenceArtwork(
	reference: ProviderReference | undefined,
	source?: EvidenceSourceDef,
) {
	const kind = source?.workKind;
	if (!isAvailableReference(reference) || kind === undefined) {
		return { kind, provider: undefined };
	}
	const { provider } = reference.origin;
	if (reference.kind.startsWith("github.") || reference.kind.startsWith("gitlab.")) {
		if (kind === "change") {
			return {
				kind: provider === "GITLAB" ? ITEM_KIND.mergeRequest : ITEM_KIND.pullRequest,
				provider,
			};
		}
		if (kind === "issue") {
			return { kind: provider === "GITLAB" ? ITEM_KIND.workItem : ITEM_KIND.issue, provider };
		}
		if (kind.startsWith("scm.")) {
			return { kind, provider };
		}
	}
	return { kind, provider: reference.kind === kind ? provider : undefined };
}

/** sourceKind is an open wire string; use evidenceSourceDef for its unknown-kind fallback. */
const EVIDENCE_SOURCE_DEFS: Record<string, EvidenceSourceDef> = {
	"scm.pull-request.core": {
		workKind: "change",
		label: "The reviewed work itself",
		icon: GitPullRequestIcon,
		badgeVariant: "outline",
		description: "Its title, description and state, as the author wrote them.",
		locator: "object",
	},
	"scm.pull-request.checks": {
		workKind: "scm.check_rollup",
		label: "CI checks and merge status",
		icon: ListChecksIcon,
		badgeVariant: "outline",
		description: "The checks and merge status reported for the reviewed commit.",
		locator: "object",
	},
	"scm.pull-request.diff": {
		workKind: "scm.file",
		label: "The code changes",
		icon: FileDiffIcon,
		badgeVariant: "outline",
		description: "The diff under review, quoted at the lines it was read from.",
		locator: "code",
	},
	"scm.pull-request.comments": {
		workKind: "scm.comment",
		label: "Comments on the reviewed work",
		icon: MessageSquareIcon,
		badgeVariant: "outline",
		description: "What people said on the request as a whole.",
		locator: "object",
	},
	"scm.repository.tree": {
		workKind: "scm.file",
		label: "Files and history in the repository",
		icon: FolderTreeIcon,
		badgeVariant: "outline",
		description:
			"Files at the reviewed commit or another commit in the captured repository history, read for context around the work.",
		locator: "code",
	},
	"scm.issue.core": {
		workKind: "issue",
		label: "The issue itself",
		icon: CircleDotIcon,
		badgeVariant: "outline",
		description: "Its title, description and state.",
		locator: "object",
	},
	"scm.issue.comments": {
		workKind: "scm.issue_comment",
		label: "Comments on the issue",
		icon: MessageSquareTextIcon,
		badgeVariant: "outline",
		description: "The discussion under the issue.",
		locator: "object",
	},
	"docs.document.core": {
		workKind: "outline.document",
		label: "The document itself",
		icon: FileTextIcon,
		badgeVariant: "outline",
		description: "The document under review, as it read at the time.",
		locator: "object",
	},
	"slack.conversation.thread": {
		workKind: "chat.thread",
		label: "The conversation",
		icon: MessagesSquareIcon,
		badgeVariant: "outline",
		description: "The chat thread under review, message by message.",
		locator: "object",
	},
	"scm.linked-work-items": {
		label: "Linked issues and requests",
		icon: LinkIcon,
		badgeVariant: "outline",
		description: "Issues and requests that the reviewed work links to, for the intent behind it.",
		locator: "object",
	},
	"scm.review-threads": {
		workKind: "scm.discussion",
		label: "Review threads on the code",
		icon: MessageSquareCodeIcon,
		badgeVariant: "outline",
		description: "Review conversations, submitted decisions and the overall review decision.",
		locator: "object",
	},
	"scm.general-review-comments": {
		workKind: "scm.comment",
		label: "Review comments",
		icon: MessageSquareQuoteIcon,
		badgeVariant: "outline",
		description: "Reviewers’ remarks about the change overall.",
		locator: "object",
	},
	"workspace.project-inventory": {
		label: "What this project contains",
		icon: Layers2Icon,
		badgeVariant: "outline",
		description: "The languages, frameworks and layout the project was found to use.",
		locator: "object",
	},
	"outline.documents": {
		label: "Referenced documents",
		icon: LibraryIcon,
		badgeVariant: "outline",
		description: "Team documentation the reviewed work links to, such as a guideline.",
		locator: "object",
	},
	"hephaestus.check-history": {
		label: "Earlier checks",
		icon: HistoryIcon,
		badgeVariant: "outline",
		description: "What past reviews of this developer’s work already recorded.",
		locator: "object",
	},
	"hephaestus.feedback-history": {
		label: "Feedback already sent",
		icon: MailCheckIcon,
		badgeVariant: "outline",
		description: "Feedback this developer has already had, so the review does not repeat it.",
		locator: "object",
	},
};

/** A source this build has no words for: named for what it is to the reader, never by its wire id. */
const UNKNOWN_SOURCE: EvidenceSourceDef = {
	label: "Another source",
	icon: FileQuestionIcon,
	badgeVariant: "outline",
	description: "A source this version of the app has no description for.",
	locator: "object",
};

/** The words for one source kind, or the neutral entry for one this build does not know. */
export function evidenceSourceDef(sourceKind: string): EvidenceSourceDef {
	return definitionFor(EVIDENCE_SOURCE_DEFS, sourceKind, UNKNOWN_SOURCE);
}

export function knownEvidenceSourceKinds(): string[] {
	return Object.keys(EVIDENCE_SOURCE_DEFS);
}

/**
 * Which side of the diff a passage was read from. The server sets `side` exactly when the source
 * kind is the diff and on no other kind, so a surface only looks for it inside a code locator.
 */
export const DIFF_SIDE_LABELS = {
	OLD: "Before",
	NEW: "After",
} satisfies Record<NonNullable<EvidenceCitation["side"]>, string>;

/** Format path:line-range; placement anchors may omit endLine, unlike citations. */
export function codeCitationLocator(span: {
	path: string;
	startLine: number;
	endLine?: number;
}): string {
	const { path, startLine, endLine } = span;
	return endLine !== undefined && endLine > startLine
		? `${path}:${startLine}–${endLine}`
		: `${path}:${startLine}`;
}

/** Citations gathered under the source they came from, in the order the sources first appear. */
export interface EvidenceSourceGroup {
	sourceKind: string;
	def: EvidenceSourceDef;
	citations: EvidenceCitation[];
}

export function groupCitationsBySource(citations: EvidenceCitation[]): EvidenceSourceGroup[] {
	const groups = new Map<string, EvidenceSourceGroup>();
	for (const citation of citations) {
		const group = groups.get(citation.sourceKind);
		if (group) {
			group.citations.push(citation);
		} else {
			groups.set(citation.sourceKind, {
				sourceKind: citation.sourceKind,
				def: evidenceSourceDef(citation.sourceKind),
				citations: [citation],
			});
		}
	}
	return [...groups.values()];
}
