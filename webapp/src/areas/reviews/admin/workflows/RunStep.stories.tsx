import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { RunStep } from "./RunStep";

const meta = preview.meta({
	component: RunStep,
	args: {
		events: [
			{
				kind: "progress",
				position: 2,
				path: ["source", "1"],
				ids: [],
				sourcePath: [],
				attempts: [],
				state: "finished",
				detailId: "read",
			},
		],
		selection: { id: "read", records: [{ value: "read", label: "Read sources" }], choose: fn() },
		loading: false,
	},
});
export const Read = meta.story({
	args: { detail: { state: "available", value: "Read README.md." } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read README.md.")).toBeVisible();
		await expect(canvas.queryByText(/linked work/iu)).not.toBeInTheDocument();
	},
});
export const UnreadLinkedWork = meta.story({
	args: {
		detail: {
			state: "available",
			value: "Read the closing issues.",
			unread: [
				{ reference: "example/private#12", reason: "NO_ACCESS" },
				{ reference: "example/app#404", reason: "NOT_FOUND" },
				{ reference: "example/app#7", reason: "PROVIDER_ERROR" },
				{ reference: "example/library#3", reason: "REPOSITORIES_NOT_STORED" },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Linked work that we could not read" }),
		).toBeVisible();
		await expect(
			canvas.getByText("example/private#12 · Hephaestus has no access to it."),
		).toBeVisible();
	},
});
export const Loading = meta.story({ args: { loading: true } });
export const Unavailable = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The details are unavailable.")).toBeVisible();
	},
});
export const NoRecord = meta.story({
	args: {
		events: [
			{
				kind: "progress",
				position: 1,
				path: ["source", "1"],
				ids: [],
				sourcePath: [],
				attempts: [],
				state: "running",
			},
		],
		selection: { id: undefined, records: [], choose: fn() },
	},
});

export const Failed = meta.story({
	args: {
		events: [
			{
				kind: "progress",
				position: 2,
				node: "judge",
				path: ["judge", "2"],
				ids: [],
				sourcePath: [],
				attempts: [
					{
						id: "1",
						call: "answer",
						attempt: 1,
						startedAt: new Date("2026-03-21T08:20:00Z"),
						endedAt: new Date("2026-03-21T08:20:03Z"),
						inputTokens: 50,
						outputTokens: 20,
						model: "Example model",
						end: "failed",
						costUsd: 0.03,
					},
				],
				state: "failed",
				reason: "INVALID_ANSWER",
			},
		],
		selection: { id: undefined, records: [], choose: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Round 2/u)).toBeVisible();
		await expect(canvas.getByText(/The answer did not meet the requirements/u)).toBeVisible();
		await expect(canvas.getByText(/Example model · Failed · \$0.03/u)).toBeVisible();
	},
});

export const Rejection = meta.story({
	args: {
		detail: {
			state: "available",
			failure: {
				reason: "The line is outside the file.",
				field: "problems[0].line",
				answer: "Line 89",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("problems[0].line")).toBeVisible();
		await expect(canvas.getByText("Line 89")).toBeVisible();
	},
});
export const HiddenRejection = meta.story({
	args: {
		detail: {
			state: "unavailable",
			failure: { reason: "Private reason", field: "private", answer: "Private answer" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/private/iu)).not.toBeInTheDocument();
	},
});
export const Expired = meta.story({ args: { detail: { state: "expired" } } });
export const Deleted = meta.story({ args: { detail: { state: "deleted" } } });
