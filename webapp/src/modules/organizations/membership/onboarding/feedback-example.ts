import type {
	AskedCriterion,
	ItemRef,
	RecordedCheck,
	ReviewAnswers,
	WorkEvidence,
	WorkFinding,
} from "@/api/types.gen";
import type { PracticeFeedbackCardEntry } from "@/domain/feedback/feedback-card-model";
import { text } from "@/domain/feedback/feedback-text";
import { getGroupVisual } from "@/domain/learning/group-visuals";
import { exampleChanges } from "@/modules/organizations/membership/example-changes";

/**
 * A made-up piece of feedback and the two reviews behind it, in a made-up web shop: a bug fix that
 * came without a test, then a revision that added one. It belongs to the page, not to the stories,
 * so a change to a test fixture cannot change what the example teaches. Nothing in it has an address:
 * no link in the example leaves it.
 */
export interface FeedbackExample {
	card: PracticeFeedbackCardEntry;
	/** The change that the reader follows from the card. */
	work: ItemRef;
	/** The first review of that work, which found the missing test. */
	found: ReviewAnswers;
	/** The review of the revised work, after the author added the test. */
	revised: ReviewAnswers;
}

const DAY_MS = 86_400_000;

const PRACTICE = { slug: "example-tests", name: "Include tests with the change" };
const TESTING = { slug: "example-testing", name: "Testing your changes", color: "amber" };

const TEST_QUESTION: Omit<AskedCriterion, "checks"> = {
	key: "example-tests",
	question: "Does a test fail without the fix?",
	expectation: "A test covers the case from the bug report.",
	form: "DECISION",
	options: [
		{
			key: "yes",
			label: "Yes",
			description: "A test covers the case that failed.",
			interpretation: "MET",
		},
		{
			key: "no",
			label: "No",
			description: "No test covers the case that failed.",
			interpretation: "NOT_MET",
		},
	],
	complete: true,
	notChecked: [],
};

/** One question that the review answered, and the one Finding that it led to. */
function answers(
	check: Pick<RecordedCheck, "id" | "optionKey" | "explanation" | "recordedAt" | "evidence">,
	finding: Pick<WorkFinding, "kind" | "severity" | "statement" | "explanation" | "evidence">,
): ReviewAnswers {
	return {
		criteria: [
			{
				...TEST_QUESTION,
				checks: [{ status: "ANSWERED", fromPerson: false, people: [], disputes: [], ...check }],
			},
		],
		findings: [
			{
				id: `${check.id}-finding`,
				versionId: `${check.id}-finding-1`,
				state: "ACTIVE",
				quoteHidden: false,
				explains: [check.id],
				basis: [],
				learning: [],
				disputes: [],
				...finding,
			},
		],
	};
}

function quoted(path: string, startLine: number, endLine: number, quote: string): WorkEvidence {
	return {
		kind: "LOCATION",
		ofReviewedWork: true,
		open: true,
		quoteErased: false,
		partType: "changed_file",
		partKey: path,
		side: "NEW",
		startLine,
		endLine,
		quote,
	};
}

/** The example is dated a few days before the reader opened it. */
export function feedbackExample(now: Date): FeedbackExample {
	const { coupon, work, noun } = exampleChanges();
	const daysAgo = (days: number) => new Date(now.getTime() - days * DAY_MS);
	const { Icon } = getGroupVisual("TestTube", TESTING.color);

	return {
		work,
		card: {
			feedbackId: "example-feedback",
			practiceSlug: PRACTICE.slug,
			name: PRACTICE.name,
			group: { ...TESTING, icon: Icon },
			headline: "Bug fixes arrive without a test that would catch the bug again",
			body: `${coupon.reference.nativeLabel} fixed the coupon check and ${work.reference.nativeLabel} fixed how discounts round. Neither added a test that fails without the fix, so the same bug can come back without anyone noticing.`,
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
		found: answers(
			{
				id: "example-check-found",
				optionKey: "no",
				recordedAt: daysAgo(5),
				explanation: `The change moves the rounding after the discount in \`cartTotal\`. No test in the ${noun.one} checks a discounted total.`,
				evidence: [
					{
						kind: "SEARCH",
						ofReviewedWork: true,
						open: true,
						quoteErased: false,
						searchedFor: "a test that checks a discounted cart total",
					},
				],
			},
			{
				kind: "NEGATIVE",
				severity: "MAJOR",
				statement: "No test covers a discounted total",
				explanation:
					"The bug report's case, 15% off 9.99, appears in no test. If the old rounding comes back, nothing fails.",
				evidence: [
					quoted(
						"src/cart/total.ts",
						41,
						42,
						"const discounted = subtotal * (1 - discount);\nreturn Math.round(discounted * 100) / 100;",
					),
				],
			},
		),
		revised: answers(
			{
				id: "example-check-revised",
				optionKey: "yes",
				recordedAt: daysAgo(4),
				explanation:
					"The test takes 15% off 9.99 and expects 8.49. With the old rounding, it fails.",
				evidence: [],
			},
			{
				kind: "POSITIVE",
				statement: "A test now checks the discounted total from the bug report",
				explanation: "If the old rounding comes back, this test fails.",
				evidence: [
					quoted(
						"test/cart/total.test.ts",
						58,
						60,
						'it("rounds after the discount", () => {\n  expect(cartTotal([item(9.99)], 0.15)).toBe(8.49);\n});',
					),
				],
			},
		),
	};
}
