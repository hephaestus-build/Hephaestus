import {
	CircleHelpIcon,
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
import type { ActivityAction } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import type { Glyph, Artwork, LibraryAdapter } from "@/integrations/define-integration";
import { ITEM_KIND } from "@/lib/item-kinds";

export type ActivityKind = ActivityAction["kind"];

export interface ActivityKindDef {
	icon: Glyph;
	/** What happened, as a line of the history names it: "Merged", "Approved". */
	label: string;
	/** A lifecycle event reads by its label. A comment piles up, so it reads by its count. */
	chip: "label" | "count";
	/**
	 * Whom it counts for. A review, a comment or an opening is the actor's own doing; a merge or a
	 * close is counted for the work's author, who is not necessarily the person who merged or closed it.
	 */
	credit: "actor" | "author";
}

export const UNKNOWN_ACTIVITY_KIND_DEF: Omit<ActivityKindDef, "credit"> = {
	icon: CircleHelpIcon,
	label: "Unknown activity",
	chip: "label",
};

/**
 * One registry for what someone did, in the order the server lists a piece of work's actions.
 */
export const ACTIVITY_KIND_DEFS = {
	PULL_REQUEST_OPENED: {
		icon: GitPullRequestIcon,
		label: "Opened",
		chip: "label",
		credit: "actor",
	},
	PULL_REQUEST_MERGED: {
		icon: GitMergeIcon,
		label: "Merged",
		chip: "label",
		credit: "author",
	},
	PULL_REQUEST_CLOSED: {
		icon: GitPullRequestClosedIcon,
		label: "Closed",
		chip: "label",
		credit: "author",
	},
	REVIEW_APPROVED: {
		icon: CheckIcon,
		label: "Approved",
		chip: "label",
		credit: "actor",
	},
	REVIEW_CHANGES_REQUESTED: {
		icon: FileDiffIcon,
		label: "Changes requested",
		chip: "label",
		credit: "actor",
	},
	REVIEW_COMMENTED: {
		icon: EyeIcon,
		label: "Commented",
		chip: "label",
		credit: "actor",
	},
	COMMENTED: {
		icon: MessagesSquareIcon,
		label: "In conversations",
		chip: "count",
		credit: "actor",
	},
	CODE_COMMENTED: {
		icon: CodeXmlIcon,
		label: "On code",
		chip: "count",
		credit: "actor",
	},
	ISSUE_OPENED: {
		icon: CircleDotIcon,
		label: "Opened",
		chip: "label",
		credit: "actor",
	},
	ISSUE_CLOSED: {
		icon: CircleCheckIcon,
		label: "Closed",
		chip: "label",
		credit: "author",
	},
} as const satisfies Record<ActivityKind, ActivityKindDef>;

/**
 * Every kind in the server's order of a piece of work's actions. A kind the server adds fails the
 * registry above; its unit test holds this list to the registry's keys.
 */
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
] as const satisfies readonly ActivityKind[];

export interface ActivityGrammar {
	adapter?: LibraryAdapter;
	artwork?: Artwork;
}

const actions: Record<ActivityKind, [kind: string, state?: string]> = {
	PULL_REQUEST_OPENED: [ITEM_KIND.pullRequest, "OPEN"],
	PULL_REQUEST_CLOSED: [ITEM_KIND.pullRequest, "CLOSED"],
	PULL_REQUEST_MERGED: [ITEM_KIND.pullRequest, "MERGED"],
	REVIEW_APPROVED: [ITEM_KIND.pullRequestReview, "APPROVED"],
	REVIEW_COMMENTED: [ITEM_KIND.pullRequestReview, "COMMENTED"],
	REVIEW_CHANGES_REQUESTED: [ITEM_KIND.pullRequestReview, "CHANGES_REQUESTED"],
	COMMENTED: ["scm.comment"],
	CODE_COMMENTED: ["scm.comment"],
	ISSUE_OPENED: [ITEM_KIND.issue, "OPEN"],
	ISSUE_CLOSED: [ITEM_KIND.issue, "CLOSED"],
};

function glyph({ adapter, artwork }: ActivityGrammar, fallback: Glyph, kind: string) {
	return artwork?.kind?.(kind) ?? adapter?.mark ?? fallback;
}

export function activityKind(kind: ActivityKind, grammar: ActivityGrammar = {}) {
	const def = definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF);
	if (!grammar.adapter || !Object.hasOwn(actions, kind)) {
		return { ...def, ink: undefined };
	}
	const [itemKind, code] = actions[kind];
	const state = code === undefined ? undefined : grammar.artwork?.state?.(itemKind, code);
	return { ...def, icon: state?.icon ?? glyph(grammar, def.icon, itemKind), ink: state?.ink };
}
