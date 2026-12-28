import type { EvidenceCitation, ItemRef, Problem, ResultDetail } from "@/api/types.gen";
import { text } from "@/components/practice-vocabulary/feedback-text";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import type { PracticeFeedbackCardEntry } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { ITEM_KIND, type ItemProvider } from "@/lib/item-kinds";

/**
 * A made-up piece of feedback and the two reviews behind it, in a made-up web shop: a bug fix that
 * came without a test, then a revision that added one. It belongs to onboarding, not to the stories,
 * so a change to a test fixture cannot change what the example teaches. Nothing in it has an address:
 * no link in the example leaves it.
 */
export interface FeedbackExample {
	card: PracticeFeedbackCardEntry;
	/** The pull request that the reader follows from the card. */
	work: ItemRef;
	/** The first review of that work, which found the missing test. */
	found: ResultDetail;
	/** The review of the revised work, after the author added the test. */
	revised: ResultDetail;
}

const DAY_MS = 86_400_000;

/** How the provider names a piece of work: #34 on GitHub, !34 on GitLab. */
function exampleWorkLabel(number: number, provider: ItemProvider | undefined): string {
	return `${provider === "GITLAB" ? "!" : "#"}${number}`;
}

/** A made-up pull request or merge request, with no address: nothing in the example opens. */
function exampleWork(number: number, provider: ItemProvider | undefined): ItemRef {
	return {
		id: `example-${number}`,
		kind: ITEM_KIND.pullRequest,
		provider: provider ?? "GITHUB",
		label: exampleWorkLabel(number, provider),
		container: "example/web-shop",
	};
}
const PRACTICE = { slug: "example-tests", name: "Include tests with the change" };
const TESTING = { slug: "example-testing", name: "Testing your changes", color: "amber" };

function cited(fields: Partial<EvidenceCitation>): EvidenceCitation {
	return {
		sourceKind: "scm.pull-request.diff",
		sourcePath: null,
		path: null,
		side: null,
		commit: null,
		startLine: null,
		endLine: null,
		quote: null,
		verification: null,
		...fields,
	};
}

function result(
	fields: Pick<ResultDetail, "id" | "reviewId" | "item" | "outcome" | "recordedAt"> &
		Partial<ResultDetail>,
): ResultDetail {
	return {
		practiceSlug: PRACTICE.slug,
		practiceName: PRACTICE.name,
		severity: null,
		summary: null,
		origin: "EVENT",
		currentness: "CURRENT",
		unverifiableReason: null,
		capturedAt: null,
		markedIncorrectAt: null,
		markedIncorrectReason: null,
		acceptedAt: null,
		practiceVersionId: null,
		practiceVersionNumber: null,
		itemVersion: null,
		explanation: null,
		evidence: null,
		notRead: null,
		problems: [],
		example: null,
		coverage: null,
		endedAt: null,
		endReason: null,
		feedback: [],
		...fields,
	};
}

/**
 * The example, dated a few days before `now` so it reads as recent. It takes the time and the provider
 * from its caller, so it reads no clock during render and names the work as the reader's forge does.
 */
export function feedbackExample(now: Date, provider?: ItemProvider): FeedbackExample {
	const daysAgo = (days: number) => new Date(now.getTime() - days * DAY_MS);
	const label = (number: number) => exampleWorkLabel(number, provider);
	const coupon = exampleWork(28, provider);
	const work = {
		...exampleWork(34, provider),
		title: "Fix rounding of discounts in the cart total",
	};
	const { Icon } = getGroupVisual("TestTube", TESTING.color);

	const missingTest: Problem = {
		id: "example-problem-34",
		resultId: "example-result-34-found",
		position: 0,
		key: null,
		basis: null,
		severity: "MAJOR",
		summary: "No test covers a discounted total",
		explanation:
			"No test covers the reported case of 15% off 9.99. The tests would still pass if the old rounding bug returned.",
		nextStep: "Add a test that takes 15% off 9.99 and expects 8.49.",
		citations: [
			cited({
				path: "src/cart/total.ts",
				side: "NEW",
				startLine: 41,
				endLine: 42,
				quote:
					"const discounted = subtotal * (1 - discount);\nreturn Math.round(discounted * 100) / 100;",
			}),
		],
	};

	return {
		work,
		card: {
			feedbackId: "example-feedback",
			practiceSlug: PRACTICE.slug,
			practiceName: PRACTICE.name,
			group: { ...TESTING, icon: Icon },
			headline: "Bug fixes arrive without a test that would catch the bug again",
			body: `${label(28)} fixed the coupon check and ${label(34)} fixed how discounts round. Neither added a test that fails without the fix, so the same bug can come back without anyone noticing.`,
			reviewedWork: [
				{ ref: coupon, date: daysAgo(12), outcome: "NOT_MET" },
				{ ref: work, date: daysAgo(5), outcome: "NOT_MET" },
			],
			cleanWork: [],
			cleanNeeded: 3,
			nextStep: "When you fix a bug, first add a test that fails because of it.",
			condition: [text("Resolves when three pieces of work in a row come back clean.")],
			state: "new",
			timestamp: daysAgo(5),
			preparedAt: daysAgo(5),
		},
		found: result({
			id: "example-result-34-found",
			reviewId: "example-review-34-1",
			item: work,
			outcome: "NOT_MET",
			severity: "MAJOR",
			recordedAt: daysAgo(5),
			summary: "The fix has no test for the case that failed",
			explanation:
				"The change moves the rounding after the discount in `cartTotal`. No test in the pull request checks a discounted total.",
			problems: [missingTest],
			evidence: {
				citations: [],
				openQuestions: [],
				inapplicability: null,
				search: {
					lookedFor: "a test that checks a discounted cart total",
					consulted: ["scm.pull-request.diff", "scm.repository.tree"],
					boundary: "the test files in the pull request and the repository's test folder",
				},
			},
		}),
		revised: result({
			id: "example-result-34-revised",
			reviewId: "example-review-34-2",
			item: work,
			outcome: "MET",
			recordedAt: daysAgo(4),
			summary: "A test now checks the discounted total from the bug report",
			explanation:
				"The new commit adds a test that takes 15% off 9.99 and expects 8.49. With the old rounding, it fails.",
			evidence: {
				citations: [
					cited({
						path: "test/cart/total.test.ts",
						side: "NEW",
						startLine: 58,
						endLine: 60,
						quote:
							'it("rounds after the discount", () => {\n  expect(cartTotal([item(9.99)], 0.15)).toBe(8.49);\n});',
					}),
				],
				openQuestions: [],
				inapplicability: null,
				search: null,
			},
		}),
	};
}
