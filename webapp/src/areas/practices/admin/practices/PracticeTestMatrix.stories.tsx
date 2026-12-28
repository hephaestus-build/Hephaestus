import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { ResultOutcome } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import type { Comparison, VersionTest } from "./calibration";
import { finished, report, savedCase } from "./calibration-fixtures";
import { PracticeTestMatrix } from "./PracticeTestMatrix";

const examples = [
	[
		"Restore keyboard focus",
		"Open the dialog in Safari. Press Escape and check focus.",
		"The key and browser are named, so the earlier check accepts the steps.",
		"The instructions do not say which control should get focus.",
	],
	[
		"Keep the selected unit",
		"Choose miles and reload the page.",
		"The earlier check accepts a reload as verification.",
		"The tester needs to know whether miles should stay selected.",
	],
	[
		"Show the previous month",
		"Check the monthly report.",
		"The instructions do not say which month should appear.",
		"The draft accepts the name of the report as a complete test.",
	],
	[
		"Preserve a search",
		"Filter the list and go back.",
		"There is no example query or expected list.",
		"The draft counts navigation as a check of the results.",
	],
	[
		"Sort by due date",
		"Sort the tasks.",
		"Neither the direction nor the expected first task is given.",
		"The draft treats the action alone as a test.",
	],
	[
		"Reopen a pinned tab",
		"In Safari, pin a tab. Restart. The tab stays pinned.",
		"The earlier check asks for an operating system.",
		"Safari and the expected result are enough to repeat this test.",
	],
	[
		"Show the local time",
		"Set Berlin time and open the calendar.",
		"The earlier check accepts the named time zone.",
		"There is no meeting time to compare with the calendar.",
	],
	["Move the dialog", "Drag the dialog and check the position."],
	["Edit a group", "Rename Labs to Seminar. Refresh. The list reads Seminar."],
	["Remove a draft", "Delete the draft. It disappears from Drafts."],
	["Choose a language", "Choose English. The heading changes to Home."],
	["Start a second export", "Run two exports. Both files appear in Downloads."],
	["Cancel an upload", "Cancel a file upload. The file stays out of Files."],
	["Save a shortcut", "Try the shortcut."],
	["Send an invitation", "Test the invitation flow."],
	["Restore the chart", "Check the chart again."],
	["Open a transcript", "Try a transcript."],
	["Change text size", "Increase the text size."],
	["Refresh the session", "Check sign-in."],
	["Leave a course", "Leave the course and open Courses."],
];
function test(index: number, draft: boolean): VersionTest {
	const [, quote, prior, next] = examples[index];
	const changed = index < 7;
	const metBefore = index < 2 || index === 6 || (index >= 8 && index < 13);
	const met = changed && draft ? !metBefore : metBefore;
	const base = finished(draft ? 8 : 7, met);
	const reason =
		(draft ? next : prior) ??
		(met
			? "A reader can compare the final screen with the stated result."
			: "The instructions stop before saying what the reader should see.");
	return {
		...base,
		title: draft ? "Draft · Version 8" : "In use · Version 7",
		reviewId: `test-${index}-${draft}`,
		cost: draft ? 0.09 : 0.11,
		elapsedSeconds: draft ? 10 : 14,
		questions: [],
		repeatedOutcomes: draft && index === 2 ? ["MET", "MET", "NOT_MET", "MET"] : undefined,
		outcome: {
			outcome: met ? "MET" : "NOT_MET",
			summary: met ? "The test can be repeated." : "The test leaves a step open.",
			explanation: reason,
			citations: [{ source: "Description", path: "Testing", startLine: 3, endLine: 3, quote }],
			problems: [],
		},
		steps: (
			<Collapsible>
				<CollapsibleSummary>View steps</CollapsibleSummary>
				<CollapsibleContent>
					Read the description and checked the steps against the expected result.
				</CollapsibleContent>
			</Collapsible>
		),
	};
}
const reports: Comparison[] = examples.map(([workTitle], index) => ({
	workTitle,
	saved: {
		...savedCase,
		caseRef: `case-${index}`,
		itemId: String(51 + index),
		note: undefined,
		noteEditedAt: undefined,
		limitations: [],
	},
	tests: [test(index, false), test(index, true)],
}));

function WithExpectations() {
	const [answers, setAnswers] = useState<(ResultOutcome | undefined)[]>(
		reports.map(({ tests }, index) => {
			if (index >= 5 && index < 10) return undefined;
			return tests[index < 2 ? 1 : 0].outcome?.outcome;
		}),
	);
	return (
		<PracticeTestMatrix
			reports={reports.map((row, index) => {
				const expected = answers[index];
				const oldMatch = expected === row.tests[0].outcome?.outcome;
				const newMatch = expected === row.tests[1].outcome?.outcome;
				return {
					...row,
					expected,
					verdict: !expected
						? undefined
						: oldMatch === newMatch
							? "same"
							: newMatch
								? "better"
								: "worse",
					onExpect: (choice) => setAnswers((current) => current.with(index, choice)),
				};
			})}
		/>
	);
}
const meta = preview.meta({
	component: PracticeTestMatrix,
	parameters: { layout: "padded" },
	args: { reports },
});
export const OneCase = meta.story({ args: { reports: [report] } });
export const Empty = meta.story({ args: { reports: [] } });
export const ChangedAnswers = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "7 Changed" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "3 from Met to Not met" }));
		await expect(canvas.queryByText("Show the previous month")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /Restore keyboard focus/u }));
		await expect(canvas.getByText(/key and browser are named/u)).toBeVisible();
		await expect(canvas.getByText(/which control should get focus/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear filter" }));
		await userEvent.click(canvas.getByRole("button", { name: "13 Same" }));
		await expect(canvas.getByText("Open a transcript")).toBeVisible();
	},
});
export const ExpectedAnswers = meta.story({
	render: () => <WithExpectations />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "3 Worse" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "10 Same" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Reopen a pinned tab/u }));
		const met = canvas.getByRole("button", { name: "Met" });
		await userEvent.click(met);
		await expect(canvas.getByRole("button", { name: "3 Better" })).toBeVisible();
		await userEvent.click(met);
		await expect(canvas.getByRole("button", { name: "2 Better" })).toBeVisible();
	},
});
export const Decision = meta.story({
	render: () => (
		<div className="mx-auto max-w-5xl space-y-6">
			<WithExpectations />
			<div className="flex flex-wrap gap-2">
				<Button onClick={fn()}>Use this version</Button>
				<Button variant="outline" onClick={fn()}>
					Edit workflow
				</Button>
			</div>
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	render: () => <WithExpectations />,
});
export const Dark = meta.story({ globals: { theme: "dark" }, render: () => <WithExpectations /> });
