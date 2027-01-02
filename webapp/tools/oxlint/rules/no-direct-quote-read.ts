import path from "node:path";

import { defineRule, type ESTree } from "@oxlint/plugins";

import { WEBAPP_ROOT } from "./owned-interaction.ts";

/**
 * The reads whose answer holds text from a person's work. The generated types show a `quote` in
 * each, and the test of this rule compares them with this list. `getEvidence`, `getMyRunStep`
 * and `getStep` answer with the text itself, so the types cannot show it.
 */
export const QUOTE_READS = [
	"getBoardEvidence",
	"getEvidence",
	"getMyRunStep",
	"getOwnCheck",
	"getOwnEvidence",
	"getPracticeComparison",
	"getPracticeTrial",
	"getReviewAnswers",
	"getReviewCall",
	"getReviewCheck",
	"getReviewProblem",
	"getStep",
];

/**
 * The files that still read directly, each with its reads. An entry leaves in the commit that
 * changes its read, and the rule reports an entry that is no longer true. Add none.
 */
export const NOT_YET: Record<string, readonly string[]> = {
	"src/areas/reviews/hooks/use-check-controller.ts": ["getReviewCheck"],
	"src/areas/reviews/hooks/use-review-call-detail.ts": ["getReviewCall"],
	"src/areas/reviews/hooks/use-review-selection.ts": ["getReviewCheck"],
	"src/routes/_authenticated/w/$workspaceSlug/admin/practices/-Calibration.tsx": [
		"getPracticeComparison",
	],
	"src/routes/_authenticated/w/$workspaceSlug/admin/practices/-PracticeProposals.tsx": [
		"getPracticeTrial",
	],
	"src/routes/_authenticated/w/$workspaceSlug/admin/practices/-use-workflow-test.ts": [
		"getPracticeTrial",
	],
	"src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-PracticeReviewDrawer.tsx": [
		"getPracticeTrial",
		"getReviewProblem",
	],
};

const EVIDENCE_READS = new Set(["useEvidenceRead", "useEvidenceReads"]);

const READ_OF_OPTIONS = new Map(
	QUOTE_READS.flatMap((read) => [
		[`${read}Options`, read],
		[`${read}InfiniteOptions`, read],
	]),
);

function isArgumentOfAnEvidenceRead(options: ESTree.Node): boolean {
	let inner = options;
	for (let outer = options.parent; outer !== null; outer = outer.parent) {
		if (
			outer.type === "CallExpression" &&
			outer.callee !== inner &&
			outer.callee.type === "Identifier" &&
			EVIDENCE_READS.has(outer.callee.name)
		) {
			return true;
		}
		inner = outer;
	}
	return false;
}

export const noDirectQuoteRead = defineRule({
	meta: {
		type: "problem",
		docs: {
			description:
				"An answer that holds a quote from a person's work is read through `useEvidenceRead` or `useEvidenceReads` (`@/runtime/tanstack-query/use-evidence-read`). A direct `useQuery` keeps the answer in the cache after the reader has left, and shows it again before the server has checked the reader's access.",
		},
		messages: {
			direct:
				"Pass `{{options}}(…)` to `useEvidenceRead` or `useEvidenceReads` as its argument. This answer holds a quote from a person's work, so a page shows it only from a read that it made itself (DESIGN.md § An answer with quotes).",
			converted:
				"This file no longer reads `{{read}}` directly. Remove the read from this file's entry in `NOT_YET` of the rule `no-direct-quote-read`.",
		},
	},
	create(context) {
		const file = path.relative(WEBAPP_ROOT, context.filename).split(path.sep).join("/");
		const notYet = new Set(NOT_YET[file]);
		const direct = new Set<string>();
		return {
			CallExpression(node) {
				if (node.callee.type !== "Identifier") {
					return;
				}
				const read = READ_OF_OPTIONS.get(node.callee.name);
				if (read === undefined || isArgumentOfAnEvidenceRead(node)) {
					return;
				}
				if (notYet.has(read)) {
					direct.add(read);
					return;
				}
				context.report({ node, messageId: "direct", data: { options: node.callee.name } });
			},
			"Program:exit"(node) {
				for (const read of notYet) {
					if (!direct.has(read)) {
						context.report({ node, messageId: "converted", data: { read } });
					}
				}
			},
		};
	},
});
