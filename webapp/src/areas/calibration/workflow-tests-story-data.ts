import type { WorkflowTestRow } from "./workflow-tests";

const done = { running: false, incomplete: false };

/** Invented test cases of a review workflow, one for each reading. */
export const TEST_ROWS: WorkflowTestRow[] = [
	{
		id: "1",
		level: "case-1~describe-what-and-why",
		testCase: "Add retry to the sync job #412",
		practice: "Describe what and why",
		expected: "NOT_MET",
		inUse: { ...done, outcome: "NOT_MET" },
		tested: {
			...done,
			outcome: "MET",
			summary: "The description names the change and its reason.",
		},
		reading: "NOW_WRONG",
	},
	{
		id: "2",
		level: "case-2~describe-what-and-why",
		testCase: "Remove the legacy export !88",
		practice: "Describe what and why",
		expected: "MET",
		inUse: { ...done, outcome: "COULD_NOT_DETERMINE" },
		tested: { ...done, outcome: "COULD_NOT_DETERMINE" },
		reading: "STILL_WRONG",
	},
	{
		id: "3",
		level: "case-3~test-the-change",
		testCase: "Cache the team list #430",
		practice: "Test the change",
		about: "Author · Ada Lovelace",
		expected: "NOT_MET",
		inUse: { ...done, outcome: "MET" },
		tested: { ...done, outcome: "NOT_MET", summary: "The new cache path has no test." },
		reading: "NOW_RIGHT",
	},
	{
		id: "4",
		level: "case-1~test-the-change",
		testCase: "Add retry to the sync job #412",
		practice: "Test the change",
		expected: "MET",
		inUse: { ...done, outcome: "MET" },
		tested: { ...done, outcome: "MET" },
		reading: "STILL_RIGHT",
	},
	{
		id: "5",
		level: "case-4~test-the-change",
		testCase: "Rename the settings route #441",
		practice: "Test the change",
		inUse: { ...done, outcome: "DOES_NOT_APPLY" },
		tested: { ...done, outcome: "DOES_NOT_APPLY" },
		reading: "NO_EXPECTED_ANSWER",
	},
	{
		id: "6",
		level: "case-5~describe-what-and-why",
		testCase: "Fix the time zone of the weekly digest #450",
		practice: "Describe what and why",
		expected: "MET",
		inUse: { ...done, outcome: "MET" },
		tested: { running: false, incomplete: true, outcome: "MET" },
		reading: "INCOMPLETE",
	},
];
