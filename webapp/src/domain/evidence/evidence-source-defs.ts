import {
	CircleDotIcon,
	FileDiffIcon,
	FileQuestionIcon,
	FileTextIcon,
	FolderTreeIcon,
	GitPullRequestIcon,
	HistoryIcon,
	ImageIcon,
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
	PaperclipIcon,
} from "lucide-react";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";

import type { EvidenceCitation } from "@/api/types.gen";

/** Code coordinates name source lines; object coordinates belong to serialized context, not the source UI. */
export type EvidenceLocator = "code" | "object";

export interface EvidenceSourceDef extends StatusDef {
	locator: EvidenceLocator;
	/** The artifact on the reviewed item. Linked and workspace sources have their own origins. */
	workKind?: string;
}

function fileSource(
	label: string,
	description: string,
	icon: EvidenceSourceDef["icon"],
): EvidenceSourceDef {
	return {
		workKind: "figma.file",
		label,
		description,
		icon,
		badgeVariant: "outline",
		locator: "object",
	};
}

/** sourceKind is an open wire string; use evidenceSourceDef for its unknown-kind fallback. */
const EVIDENCE_SOURCE_DEFS: Record<string, EvidenceSourceDef> = {
	"design.content": {
		label: "Design in reading order",
		icon: Layers2Icon,
		badgeVariant: "outline",
		description: "The text and layout of the design or the selection sent from FigJam.",
		locator: "object",
	},
	"design.work.elements": {
		workKind: "design.board",
		label: "Submitted selection",
		icon: Layers2Icon,
		badgeVariant: "outline",
		description: "The items the sender selected in FigJam.",
		locator: "object",
	},
	"design.file.metadata": fileSource(
		"File name and version",
		"The file name and the latest version in Work.",
		FileTextIcon,
	),
	"design.file.pages": fileSource(
		"Design pages and frames",
		"The pages and their top-level frames or sections.",
		Layers2Icon,
	),
	"design.file.frame": fileSource(
		"Frame contents",
		"The text and components in one frame or section.",
		Layers2Icon,
	),
	"design.file.image": fileSource(
		"Frame image",
		"A picture of one frame or section in the selected version.",
		ImageIcon,
	),
	"design.file.comments": fileSource(
		"File comments",
		"Comments and replies with their locations in the design.",
		MessagesSquareIcon,
	),
	"design.file.versions": fileSource(
		"File versions",
		"Earlier versions with their dates and authors.",
		HistoryIcon,
	),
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
	"docs.document.comments": {
		workKind: "outline.document",
		label: "Comments on the document",
		icon: MessageSquareTextIcon,
		badgeVariant: "outline",
		description: "The discussion on the document.",
		locator: "object",
	},
	"docs.document.revisions": {
		workKind: "outline.document",
		label: "Earlier versions of the document",
		icon: HistoryIcon,
		badgeVariant: "outline",
		description: "When each saved version was made.",
		locator: "object",
	},
	"docs.document.attachments": {
		workKind: "outline.document",
		label: "Images and files in the document",
		icon: PaperclipIcon,
		badgeVariant: "outline",
		description: "The images and files that the document shows.",
		locator: "object",
	},
	"slack.conversation.thread": {
		workKind: "slack.thread",
		label: "The conversation",
		icon: MessagesSquareIcon,
		badgeVariant: "outline",
		description: "The chat thread under review, message by message.",
		locator: "object",
	},
	"slack.conversation.files": {
		workKind: "slack.thread",
		label: "Files in the conversation",
		icon: PaperclipIcon,
		badgeVariant: "outline",
		description: "The files that people shared in the thread.",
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
