import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Asks whether tests would notice if the change broke, and what happened to the tests that were there. */
export default {
	name: "Tests of a change",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "new_version"],
	},
	reads: [
		{ partType: "changed_file", required: true },
		{ partType: "text", required: false },
	],
	criteria: [
		{
			key: "behaviour-tested",
			question: "Would a test notice if the new behavior broke?",
			expectation: "A test in the change would fail if its main behavior broke.",
			appliesWhen:
				"The change makes the program behave differently or fixes a bug. Renaming, formatting, text and a throwaway experiment do not count.",
			instructions:
				"Name the main behavior first. Then find the test and ask whether it would fail without the new code. A test that never looks at the result notices nothing. Do not ask for a number of tests. When the change is read in several parts, collect what each part shows and answer at the end, because the places can lie in different parts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "ships-tests-with-the-change" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_test",
					label: "No test",
					description: "No test in the change touches the new behavior.",
					example: "A new sign-in check and no changed test",
					interpretation: "NOT_MET",
				},
				{
					key: "would_pass",
					label: "A test runs it, but would still pass",
					description: "A test calls the code, but checks nothing that the change is about.",
					example: 'await signIn("ada", "wrong"), and nothing looks at the result',
					interpretation: "NOT_MET",
				},
				{
					key: "would_fail",
					label: "A test would fail",
					description: "A test checks the result that the change is about.",
					example: 'expect(result.status).toBe("rejected")',
					interpretation: "MET",
				},
			],
		},
		{
			key: "tests-kept",
			question: "What happened to the existing tests?",
			expectation:
				"Every existing test still checks as much as before, or the change says why it cannot.",
			appliesWhen: "The change alters, skips or removes a test that was there before.",
			instructions:
				"Compare what each test checked before and after. Moving, renaming or splitting a test changes nothing. The reason can stand next to the test, in the text or in a commit. “It failed” is no reason. With several tests, the one without a reason decides. When the change is read in several parts, the answer of the weakest part counts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "keeps-the-test-suite-honest" }],
			form: "CATEGORY",
			options: [
				{
					key: "as_strict",
					label: "As strict or stricter",
					description: "What was checked before is still checked.",
					example: "The expected value follows the new rule, and the check is as exact as before.",
					interpretation: "MET",
				},
				{
					key: "weaker_with_reason",
					label: "Less is checked, and it says why",
					description: "A test is weaker, skipped or gone, and one reads why.",
					example: "Removed roundsToFullCents. Prices are whole cents from the start now.",
					interpretation: "MET",
				},
				{
					key: "weaker_no_reason",
					label: "Less is checked, and nobody says why",
					description: "A test is weaker, skipped or gone without a reason.",
					example: "@Disabled above the test, and no word about it",
					interpretation: "NOT_MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
