import { defineRule, type ESTree } from "@oxlint/plugins";

/**
 * The reads whose answer holds text from a person's work. The generated types show a `quote` in
 * each, and the test of this rule compares them with this list. `getEvidence`, `getMyRunStep`
 * and `getStep` answer with the text itself, so the types cannot show it.
 */
export const QUOTE_READS = [
	"getBoardEvidence",
	"getEvaluationTraceCall",
	"getEvidence",
	"getMyRunStep",
	"getOwnCheck",
	"getOwnEvidence",
	"getPracticeComparison",
	"getPracticeTrial",
	"getReviewAnswers",
	"getReviewCheck",
	"getReviewComparison",
	"getReviewProblem",
	"getStep",
];

const EVIDENCE_READS = new Set(["useEvidenceRead", "useEvidenceReads"]);

/** The generated names that start each read: its call and its query options. */
const READ_NAMES = new Set(
	QUOTE_READS.flatMap((read) => [read, `${read}Options`, `${read}InfiniteOptions`]),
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
		},
	},
	create(context) {
		return {
			CallExpression(node) {
				if (node.callee.type !== "Identifier") {
					return;
				}
				if (!READ_NAMES.has(node.callee.name) || isArgumentOfAnEvidenceRead(node)) {
					return;
				}
				context.report({ node, messageId: "direct", data: { options: node.callee.name } });
			},
		};
	},
});
