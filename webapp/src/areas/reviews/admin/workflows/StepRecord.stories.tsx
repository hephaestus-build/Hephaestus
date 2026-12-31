import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { StepRecord } from "./StepRecord";

const query = { op: "search", pattern: "Retry", scope: "tests" };
const pages = [
	{
		source: "test",
		path: "RetryTest.java",
		revision: "abc123",
		from: 5,
		to: 6,
		text: "assertEquals(2, calls);",
	},
];
const receipt = { query, status: "complete" };
const meta = preview.meta({
	component: StepRecord,
	args: { value: JSON.stringify({ kind: "read", input: query, output: { receipt, pages } }) },
});
export const Search = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /RetryTest.java/u }));
		await expect(canvas.getByText("Revision abc123")).toBeVisible();
		await expect(canvas.getByText("assertEquals(2, calls);")).toBeVisible();
	},
});
export const Answer = meta.story({
	args: {
		value: JSON.stringify({
			kind: "agent",
			prompt: "Check retries.",
			input: { evidence: [{ ...receipt, pages }] },
			output: {
				kind: "result",
				judgment: {
					summary: "The test covers a retry.",
					outcome: "MET",
					evidence: [
						{
							quotes: [
								{
									source: "test",
									revision: "abc123",
									from: 5,
									to: 5,
									quote: "assertEquals(2, calls);",
								},
							],
						},
					],
				},
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Met")).toBeVisible();
		await expect(canvas.getByText("assertEquals(2, calls);")).toBeVisible();
		await expect(canvas.getByText("The test covers a retry.")).toBeVisible();
	},
});
export const Empty = meta.story({
	args: { value: JSON.stringify({ kind: "read", input: query, output: { receipt, pages: [] } }) },
});
const longPath = "server/application/src/main/java/example/monitoring/retries/RetryTest.java";
export const QuotedFirst = meta.story({
	args: {
		value: JSON.stringify({
			kind: "agent",
			prompt: "Check retries.",
			input: {
				evidence: [
					{
						...receipt,
						pages: [
							...pages,
							{ ...pages[0], from: 55, to: 56 },
							{ ...pages[0], source: "other", path: longPath },
						],
					},
				],
			},
			output: {
				kind: "result",
				judgment: {
					summary: "The test covers a retry.",
					outcome: "MET",
					evidence: [
						{
							quotes: [
								{
									source: "other",
									revision: "abc123",
									from: 5,
									to: 5,
									quote: "assertEquals(2, calls);",
								},
							],
						},
					],
				},
			},
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByTitle(longPath)[0]).toHaveTextContent(/server.*….*RetryTest.java/u);
		await expect(canvas.queryByRole("button", { name: /^RetryTest.java/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "1 file read · RetryTest.java" }));
		await expect(canvas.getAllByRole("button", { name: /^RetryTest.java/u })).toHaveLength(2);
	},
});
export const Unavailable = meta.story({ args: { value: "{}" } });
const reference = {
	op: "search",
	mode: "issueReference",
	scope: "record",
	pattern: "issue reference",
};
export const NoIssueReference = meta.story({
	args: {
		value: JSON.stringify({
			kind: "read",
			input: reference,
			output: { receipt: { query: reference, status: "complete", matches: 0 }, pages: [] },
		}),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Search for an issue reference in the title, description and source branch"),
		).toBeVisible();
		await expect(canvas.getByText("No matches.")).toBeVisible();
	},
});
export const PartialSearch = meta.story({
	args: {
		value: JSON.stringify({
			kind: "read",
			input: reference,
			output: { receipt: { query: reference, status: "partial", matches: 0 }, pages: [] },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read status · partial")).toBeVisible();
		await expect(canvas.queryByText("No matches.")).toBeNull();
	},
});
export const MissingIssue = meta.story({
	args: {
		value: JSON.stringify({
			kind: "agent",
			prompt: "Check the issue reference.",
			input: { evidence: [{ query: reference, status: "complete", pages: [] }] },
			output: {
				kind: "result",
				judgment: {
					outcome: "NOT_MET",
					summary: "The change does not name an issue.",
					problems: [{ quotes: [], search: { query: reference, status: "complete", matches: 0 } }],
				},
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No matches.")).toBeVisible();
		await expect(canvas.queryByText("No passages recorded.")).toBeNull();
	},
});
export const Log = meta.story({ args: { value: "No changed files." } });

export const ReadWithoutText = meta.story({
	args: {
		value: JSON.stringify({
			kind: "read",
			input: { op: "source", scope: "change" },
			output: {
				receipt: {
					query: { op: "source", scope: "change" },
					status: "partial",
					scanned: 45,
					total: 200,
					matches: 45,
					omitted: [{ reason: "INCOMPLETE" }],
					cursor: "next",
				},
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("45 of 200 files")).toBeVisible();
		await expect(canvas.getByText("More remained after this read.")).toBeVisible();
		await expect(canvas.getByText("The text of this read was not kept.")).toBeVisible();
	},
});
export const RefusalsOnly = meta.story({
	args: {
		value: JSON.stringify({
			kind: "agent",
			rejections: [{ attempt: 1, reason: "TOO_LONG", field: "observations.0.statement" }],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The full record of this answer was not kept.")).toBeVisible();
		await expect(
			canvas.getByText(/Answer 1 · The answer exceeded its length limit/u),
		).toBeVisible();
	},
});
export const RefusedAnswer = meta.story({
	args: {
		value: JSON.stringify({
			kind: "agent",
			input: { evidence: [{ ...receipt, pages }] },
			failure: { reason: "BAD_QUOTE", field: "observations.0.quote" },
			rejections: [
				{ attempt: 1, reason: "INVALID_FIELD", field: "observations" },
				{ attempt: 2, reason: "BAD_QUOTE", field: "observations.0.quote" },
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Answer 2 · The quoted text did not match the source/u),
		).toBeVisible();
		await expect(canvas.queryByText("Instructions")).toBeNull();
	},
});

export const Correction = meta.story({
	args: {
		value: JSON.stringify({
			kind: "agent",
			prompt: "Check retries.",
			input: {
				evidence: [
					{
						...receipt,
						pages: [],
						matches: 0,
						omitted: [{ source: "RetryTest.java", reason: "RESOURCE_LIMIT" }],
					},
				],
			},
			turns: [
				{
					instructions: "Read the test.",
					answer: "Missing severity",
					rejected: { field: "severity", reason: "Choose a severity." },
				},
				{ instructions: "Check the severity.", read: query },
				{ instructions: "Check the new evidence." },
			],
			output: null,
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("Turn 1 · Answer refused"));
		await expect(canvas.getByText("Read the test.")).toBeVisible();
		await expect(canvas.getByText(/Choose a severity/u)).toBeVisible();
	},
});
