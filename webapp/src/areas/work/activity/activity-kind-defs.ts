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
import type { ActivityAction, WorkNoun } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import type { Glyph, Artwork, LibraryAdapter } from "@/integrations/define-integration";
import { count, countable } from "@/integrations/items/phrasing";
import { collective, ITEM_KIND } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import type { ActivityCategory } from "./activity-search";
import type { ActivityTally } from "./activity-tally";
import type { ActivityTone } from "./activity-tones";

export type ActivityKind = ActivityAction["kind"];

export interface ActivityKindDef {
	icon: Glyph;
	tone: ActivityTone;
	fill: string;
	/**
	 * What happened, as a row's chip and a chart's row name it: "Merged", "Approved". A count kind
	 * names where it happened instead: "In conversations", "On code". Always its `countLabel` with a
	 * capital, so a kind reads the same on a chip, a chart and a table.
	 */
	label: string;
	/**
	 * What a count of it is, right after the number where there is room for words: "4 opened",
	 * "82 on code".
	 */
	countLabel: string;
	/**
	 * How a row of one piece of work shows it: a lifecycle event once, by its label ("Merged"); a
	 * comment, which piles up, by its count.
	 */
	chip: "label" | "count";
	/** What one or many of it are, for accessible names and Markdown: "3 comments on code". */
	noun: WorkNoun;
	/**
	 * Whom it counts for. A review, a comment or an opening is the actor's own doing; a merge or a
	 * close is counted for the work's author, who is not necessarily the person who merged or closed it.
	 */
	credit: "actor" | "author";
	/** What it happens on, which is how a row names the work once the provider no longer has it. */
	work: "change" | "issue" | "any";
}

export const UNKNOWN_ACTIVITY_KIND_DEF: Omit<ActivityKindDef, "credit"> = {
	icon: CircleHelpIcon,
	tone: "muted",
	fill: "var(--color-chart-3)",
	label: "Unknown activity",
	countLabel: "unknown activity",
	chip: "label",
	noun: { one: "unknown activity", many: "unknown activities" },
	work: "any",
};

// An unavailable source has no provider vocabulary.
const work = collective(ITEM_KIND.pullRequest);
export function requestNoun(grammar: ActivityGrammar = {}) {
	return grammar.adapter?.nouns?.get(ITEM_KIND.pullRequest) ?? countable(work);
}

function changeNoun(verb: string, change = requestNoun()) {
	return { one: `${change.one} ${verb}`, many: `${change.many} ${verb}` };
}

/**
 * One registry for what someone did, in the order the server lists a piece of work's actions. Every
 * surface that shows a kind — a chip, a tile, a chart, a table cell, a copied line — reads it here.
 */
export const ACTIVITY_KIND_DEFS = {
	PULL_REQUEST_OPENED: {
		icon: GitPullRequestIcon,
		tone: "open",
		fill: "var(--color-chart-3)",
		label: "Opened",
		countLabel: "opened",
		chip: "label",
		noun: changeNoun("opened"),
		credit: "actor",
		work: "change",
	},
	PULL_REQUEST_MERGED: {
		icon: GitMergeIcon,
		tone: "done",
		fill: "var(--color-chart-5)",
		label: "Merged",
		countLabel: "merged",
		chip: "label",
		noun: changeNoun("merged"),
		credit: "author",
		work: "change",
	},
	PULL_REQUEST_CLOSED: {
		icon: GitPullRequestClosedIcon,
		tone: "closed",
		fill: "var(--color-chart-4)",
		label: "Closed",
		countLabel: "closed",
		chip: "label",
		noun: changeNoun("closed without merging"),
		credit: "author",
		work: "change",
	},
	REVIEW_APPROVED: {
		icon: CheckIcon,
		tone: "success",
		fill: "var(--color-chart-2)",
		label: "Approved",
		countLabel: "approved",
		chip: "label",
		noun: { one: "approval", many: "approvals" },
		credit: "actor",
		work: "change",
	},
	REVIEW_CHANGES_REQUESTED: {
		icon: FileDiffIcon,
		tone: "danger",
		fill: "var(--color-chart-4)",
		label: "Changes requested",
		countLabel: "changes requested",
		chip: "label",
		noun: { one: "review requesting changes", many: "reviews requesting changes" },
		credit: "actor",
		work: "change",
	},
	REVIEW_COMMENTED: {
		icon: EyeIcon,
		tone: "muted",
		fill: "var(--color-chart-3)",
		label: "Commented",
		countLabel: "commented",
		chip: "label",
		noun: { one: "comment-only review", many: "comment-only reviews" },
		credit: "actor",
		work: "change",
	},
	COMMENTED: {
		icon: MessagesSquareIcon,
		tone: "muted",
		fill: "var(--color-chart-3)",
		label: "In conversations",
		countLabel: "in conversations",
		chip: "count",
		noun: { one: "comment in a conversation", many: "comments in conversations" },
		credit: "actor",
		work: "any",
	},
	CODE_COMMENTED: {
		icon: CodeXmlIcon,
		tone: "muted",
		fill: "var(--color-chart-5)",
		label: "On code",
		countLabel: "on code",
		chip: "count",
		noun: { one: "comment on code", many: "comments on code" },
		credit: "actor",
		work: "change",
	},
	ISSUE_OPENED: {
		icon: CircleDotIcon,
		tone: "open",
		fill: "var(--color-chart-2)",
		label: "Opened",
		countLabel: "opened",
		chip: "label",
		noun: { one: "issue opened", many: "issues opened" },
		credit: "actor",
		work: "issue",
	},
	ISSUE_CLOSED: {
		icon: CircleCheckIcon,
		tone: "done",
		fill: "var(--color-chart-5)",
		label: "Closed",
		countLabel: "closed",
		chip: "label",
		noun: { one: "issue closed", many: "issues closed" },
		credit: "author",
		work: "issue",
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

/** "3 comments on code", "1 approval": a count of a kind as its chip and its copied line name it. */
export function countPhrase(kind: ActivityKind, amount: number, grammar?: ActivityGrammar) {
	return count(amount, activityKind(kind, grammar).noun);
}

/**
 * One piece of work's action as a row reads it: a lifecycle event by its label ("merged", "approved
 * 2 times"), a comment by its count ("3 comments on code").
 */
export function actionPhrase({ kind, count: total }: ActivityAction): string {
	const def = definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF);
	if (def.chip === "count") {
		return countPhrase(kind, total);
	}
	const label = def.label.toLowerCase();
	return total === 1 ? label : `${label} ${formatNumber(total)} times`;
}

/** A tally's non-zero counts of `kinds`, in the registry's order. */
export function tallyActions(
	tally: ActivityTally,
	kinds: readonly ActivityKind[] = ACTIVITY_KINDS,
): ActivityAction[] {
	return ACTIVITY_KINDS.filter((kind) => kinds.includes(kind))
		.map((kind) => ({ kind, count: tally[kind] }))
		.filter((action) => action.count > 0);
}

/** An absent work record can keep its event counts without identifying a source. */
export function goneWork(kinds: readonly ActivityKind[], change = requestNoun()) {
	const works = new Set(
		kinds.map((kind) => definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF).work),
	);
	if (works.has("change")) {
		return `A ${change.one} that is no longer available`;
	}
	if (works.has("issue")) {
		return "An issue that is no longer available";
	}
	return "Work that is no longer available";
}

export interface ActivityCategoryDef {
	label: string;
	icon: Glyph;
	tone: ActivityTone;
	fill: string;
	/** Every kind it holds, in the registry's order: its chart rows and its level's timeline. */
	kinds: readonly ActivityKind[];
	/**
	 * The one number its tile leads with and charts over time, what the number counts in a sentence
	 * ("3 pieces of work merged"), and — only where the tile's title does not already say it — the
	 * word after the number ("3 merged"). A headline that is not one of the kinds names its own
	 * column in the level's table: reviews count each piece of work once, however many verdicts it got.
	 */
	headline: {
		count: (tally: ActivityTally) => number;
		noun: WorkNoun;
		qualifier?: string;
		column?: string;
	};
	/** The chips under the headline: the rest of the category, or the headline's own breakdown. */
	chips: readonly ActivityKind[];
}

const REVIEW_KINDS = ["REVIEW_APPROVED", "REVIEW_CHANGES_REQUESTED", "REVIEW_COMMENTED"] as const;
const COMMENT_KINDS = ["COMMENTED", "CODE_COMMENTED"] as const;

export const ACTIVITY_CATEGORY_DEFS = {
	"pull-requests": {
		label: capitalise(work.many),
		icon: GitMergeIcon,
		tone: "done",
		fill: "var(--color-chart-5)",
		kinds: ["PULL_REQUEST_OPENED", "PULL_REQUEST_MERGED", "PULL_REQUEST_CLOSED"],
		headline: {
			count: (tally) => tally.PULL_REQUEST_MERGED,
			noun: changeNoun("merged"),
			qualifier: "merged",
		},
		chips: ["PULL_REQUEST_OPENED", "PULL_REQUEST_CLOSED"],
	},
	reviews: {
		label: "Reviews",
		icon: EyeIcon,
		tone: "accent",
		fill: "var(--color-chart-2)",
		kinds: REVIEW_KINDS,
		headline: {
			count: (tally) => tally.pullRequestsReviewed,
			noun: changeNoun("reviewed"),
			qualifier: "reviewed",
			column: "Reviewed",
		},
		chips: REVIEW_KINDS,
	},
	comments: {
		label: "Comments",
		icon: MessagesSquareIcon,
		tone: "accent",
		fill: "var(--color-chart-3)",
		kinds: COMMENT_KINDS,
		headline: {
			count: (tally) => tally.comments,
			noun: { one: "comment", many: "comments" },
			column: "Total",
		},
		chips: COMMENT_KINDS,
	},
	issues: {
		label: "Issues",
		icon: CircleDotIcon,
		tone: "open",
		fill: "var(--color-chart-2)",
		kinds: ["ISSUE_OPENED", "ISSUE_CLOSED"],
		headline: {
			count: (tally) => tally.ISSUE_OPENED,
			noun: { one: "issue opened", many: "issues opened" },
			qualifier: "opened",
		},
		chips: ["ISSUE_CLOSED"],
	},
} as const satisfies Record<ActivityCategory, ActivityCategoryDef>;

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
	const noun =
		kind === "PULL_REQUEST_OPENED" ||
		kind === "PULL_REQUEST_MERGED" ||
		kind === "PULL_REQUEST_CLOSED"
			? changeNoun(
					kind === "PULL_REQUEST_CLOSED" ? "closed without merging" : def.countLabel,
					requestNoun(grammar),
				)
			: def.noun;
	const [itemKind, code] = actions[kind];
	const state = code === undefined ? undefined : grammar.artwork?.state?.(itemKind, code);
	return { ...def, noun, icon: state?.icon ?? glyph(grammar, def.icon, itemKind), ink: state?.ink };
}

const categoryKinds = {
	"pull-requests": ITEM_KIND.pullRequest,
	reviews: ITEM_KIND.pullRequestReview,
	issues: ITEM_KIND.issue,
	comments: "scm.comment",
} satisfies Record<ActivityCategory, string>;

export function activityCategory(
	category: ActivityCategory,
	grammar: ActivityGrammar = {},
): ActivityCategoryDef {
	const def = ACTIVITY_CATEGORY_DEFS[category];
	const change = grammar.adapter?.nouns?.get(ITEM_KIND.pullRequest);
	return {
		...def,
		icon: glyph(grammar, def.icon, categoryKinds[category]),
		label: category === "pull-requests" && change ? capitalise(change.many) : def.label,
		headline:
			category === "pull-requests" || category === "reviews"
				? {
						...def.headline,
						noun: changeNoun(category === "reviews" ? "reviewed" : "merged", change),
					}
				: def.headline,
	};
}

/** A tile shows the state it counts. A category heading names the whole kind of work. */
export function activityTile(category: ActivityCategory, grammar: ActivityGrammar) {
	const def = activityCategory(category, grammar);
	let state;
	if (category === "pull-requests") {
		state = activityKind("PULL_REQUEST_MERGED", grammar);
	} else if (category === "issues") {
		state = activityKind("ISSUE_OPENED", grammar);
	}
	return { ...def, icon: state?.icon ?? def.icon, ink: state?.ink };
}
