import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { thread, notes, board } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { minutesBefore } from "@/stories/story-clock";
import { WorkHistory } from "./WorkHistory";

const meta = preview.meta({
	component: WorkHistory,
	parameters: { layout: "padded" },
	args: {
		provider: thread.origin.provider,
		events: [
			{ kind: "REPLIED", occurredAt: minutesBefore(1) },
			{ kind: "CREATED", occurredAt: minutesBefore(15) },
		],
	},
});
export const Conversation = meta.story({
	play: async ({ canvas }) => {
		const history = canvas.getByRole("list", { name: "Work history" });
		await expect(history).toHaveTextContent(/15 minutes ago/u);
		const time = history.querySelector("time");
		await expect(time?.getAttribute("title")).toMatch(/\d+:\d{2} [ap]m$/u);
	},
});
export const Document = meta.story({
	args: {
		provider: notes.origin.provider,
		events: [
			{ kind: "REVISED", occurredAt: minutesBefore(1) },
			{ kind: "PUBLISHED", occurredAt: minutesBefore(90) },
		],
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Revised")).toAppearBefore(canvas.getByText("Published"));
	},
});
export const Board = meta.story({
	args: {
		provider: board.origin.provider,
		events: [{ kind: "SUBMITTED", occurredAt: minutesBefore(15) }],
	},
});
export const Empty = meta.story({
	args: { events: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Work history")).toBeNull();
	},
});

export const NamedAndUnnamed = meta.story({
	args: {
		provider: notes.origin.provider,
		events: [
			{
				kind: "REVISED",
				occurredAt: minutesBefore(1),
				actor: exampleReference({ provider: notes.origin.provider, kind: "person", id: "42" }),
			},
			{
				kind: "PUBLISHED",
				occurredAt: minutesBefore(90),
				actor: exampleReference({
					provider: notes.origin.provider,
					kind: "person",
					id: "43",
					nativeLabel: "jo",
				}),
			},
		],
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Work history" });
		await expect(canvas.findByText("Revised")).resolves.toBeVisible();
		await expect(list).toHaveTextContent("jo");
		await expect(list).not.toHaveTextContent("Person");
	},
});

const submitter = exampleReference({
	provider: board.origin.provider,
	kind: "person",
	id: "17",
	title: "Kim Lee",
});
const submission = {
	kind: "SUBMITTED",
	actor: submitter,
	occurredAt: new Date("2026-10-19T13:02:52Z"),
};
export const SameMinute = meta.story({
	args: {
		provider: board.origin.provider,
		events: [submission, { ...submission, occurredAt: new Date("2026-10-19T13:02:01Z") }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await expect(canvas.getByText("Kim Lee")).toBeVisible();
	},
});
export const DistinctSubmissions = meta.story({
	args: {
		provider: board.origin.provider,
		events: [
			submission,
			{ ...submission, actor: { ...submitter, id: "18" } },
			{ ...submission, text: "Updated the brief" },
			{ ...submission, occurredAt: new Date("2026-10-19T13:01:52Z") },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(4);
		await expect(canvas.getByText("Updated the brief")).toBeVisible();
	},
});

const commentUrl = "https://forge.example.org/harbor/routes/-/merge_requests/12#note_63";
export const ReviewComments = meta.story({
	args: {
		provider: "GITLAB",
		discussions: {
			partial: true,
			threads: [
				{
					id: "4",
					comments: [
						{
							id: "63",
							createdAt: minutesBefore(1),
							url: commentUrl,
							body: "The test covers the return trip.",
						},
					],
				},
			],
		},
		events: [
			{
				kind: "CODE_COMMENTED",
				occurredAt: minutesBefore(1),
				text: "The test covers the return trip.",
				threadId: "4",
				path: "tests/return-trip.ts",
				line: 22,
				url: commentUrl,
			},
			{
				kind: "CODE_COMMENTED",
				occurredAt: minutesBefore(5),
				path: "src/return-trip.ts",
				text: "Please add a test for the trip back.",
			},
		],
	},
	play: async ({ canvas }) => {
		const link = await canvas.findByRole("link", { name: /tests\/return-trip.ts:22/u });
		await expect(link).toHaveAttribute("href", commentUrl);
		await expect(canvas.queryByText("The test covers the return trip.")).toBeNull();
		await expect(canvas.getByText("Please add a test for the trip back.")).toBeVisible();
		await expect(canvas.getByText("src/return-trip.ts")).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});

export const ShowEarlier = meta.story({
	args: { earlier: { hasMore: true, onLoadMore: fn() } },
	play: async ({ args, canvas }) => {
		await expect(args.earlier?.onLoadMore).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Show earlier" }));
		await expect(args.earlier?.onLoadMore).toHaveBeenCalledOnce();
	},
});
export const LoadingEarlier = meta.story({
	args: { earlier: { hasMore: true, isLoadingMore: true, onLoadMore: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
	},
});
export const EarlierFailed = meta.story({
	args: { earlier: { hasMore: true, loadMoreError: new Error("offline"), onLoadMore: fn() } },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("We could not load earlier activity")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.earlier?.onLoadMore).toHaveBeenCalledOnce();
	},
});
