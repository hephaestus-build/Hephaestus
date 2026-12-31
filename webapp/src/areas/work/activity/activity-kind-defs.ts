import {
	CheckIcon,
	CodeXmlIcon,
	MessagesSquareIcon,
	EyeIcon,
	FileDiffIcon,
	GitMergeIcon,
	GitPullRequestClosedIcon,
	GitPullRequestIcon,
	CircleCheckIcon,
	CircleDotIcon,
} from "lucide-react";
import type { SourceOccurrence } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import type { Glyph, Artwork, LibraryAdapter } from "@/integrations/define-integration";
import { ITEM_KIND } from "@/lib/item-kinds";

/** The events of a pull request, a merge request and an issue that the history draws in one way for every code tool. */
export const ACTIVITY_KINDS = [
	"PULL_REQUEST_OPENED",
	"PULL_REQUEST_MERGED",
	"PULL_REQUEST_CLOSED",
	"REVIEW_APPROVED",
	"REVIEW_CHANGES_REQUESTED",
	"REVIEW_COMMENTED",
	"COMMENTED",
	"CODE_COMMENTED",
	"ISSUE_OPENED",
	"ISSUE_CLOSED",
] as const;

export type ActivityKind = (typeof ACTIVITY_KINDS)[number];

export interface ActivityKindDef {
	icon: Glyph;
	/** What happened, as a line of the history names it: "Merged", "Approved". */
	label: string;
	/** The kind of work, and the state of it that this event gives, whose icon the event has. */
	item: readonly [kind: string, state?: string];
}

export const ACTIVITY_KIND_DEFS = {
	PULL_REQUEST_OPENED: {
		icon: GitPullRequestIcon,
		label: "Opened",
		item: [ITEM_KIND.pullRequest, "OPEN"],
	},
	PULL_REQUEST_MERGED: {
		icon: GitMergeIcon,
		label: "Merged",
		item: [ITEM_KIND.pullRequest, "MERGED"],
	},
	PULL_REQUEST_CLOSED: {
		icon: GitPullRequestClosedIcon,
		label: "Closed",
		item: [ITEM_KIND.pullRequest, "CLOSED"],
	},
	REVIEW_APPROVED: {
		icon: CheckIcon,
		label: "Approved",
		item: [ITEM_KIND.pullRequestReview, "APPROVED"],
	},
	REVIEW_CHANGES_REQUESTED: {
		icon: FileDiffIcon,
		label: "Changes requested",
		item: [ITEM_KIND.pullRequestReview, "CHANGES_REQUESTED"],
	},
	REVIEW_COMMENTED: {
		icon: EyeIcon,
		label: "Reviewed with comments",
		item: [ITEM_KIND.pullRequestReview, "COMMENTED"],
	},
	COMMENTED: {
		icon: MessagesSquareIcon,
		label: "Commented",
		item: ["scm.comment"],
	},
	CODE_COMMENTED: {
		icon: CodeXmlIcon,
		label: "Commented on code",
		item: ["scm.comment"],
	},
	ISSUE_OPENED: {
		icon: CircleDotIcon,
		label: "Opened",
		item: [ITEM_KIND.issue, "OPEN"],
	},
	ISSUE_CLOSED: {
		icon: CircleCheckIcon,
		label: "Closed",
		item: [ITEM_KIND.issue, "CLOSED"],
	},
} as const satisfies Record<ActivityKind, ActivityKindDef>;

export interface ActivityGrammar {
	adapter?: LibraryAdapter;
	artwork?: Artwork;
}

function glyph({ adapter, artwork }: ActivityGrammar, fallback: Glyph, kind: string) {
	return artwork?.kind?.(kind) ?? adapter?.mark ?? fallback;
}

/** How the history draws an event of a code tool. */
function draw({ icon, label, item }: ActivityKindDef, grammar: ActivityGrammar) {
	if (!grammar.adapter) {
		return { icon, label, ink: undefined };
	}
	const [itemKind, code] = item;
	const state = code === undefined ? undefined : grammar.artwork?.state?.(itemKind, code);
	return { icon: state?.icon ?? glyph(grammar, icon, itemKind), label, ink: state?.ink };
}

/** An event that every code tool has, as the history draws it. Any other event is its tool's own. */
export function activityKind(kind: SourceOccurrence["kind"], grammar: ActivityGrammar = {}) {
	const def = definitionFor<ActivityKindDef, undefined>(ACTIVITY_KIND_DEFS, kind, undefined);
	return def && draw(def, grammar);
}
