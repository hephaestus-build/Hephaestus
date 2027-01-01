import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { ActivityLog } from "./ActivityLog";
import { ACTIVITY_ENTRIES } from "./fixtures";

const paging = { hasMore: false, isLoadingMore: false, onLoadMore: fn() };
const retry = fn();

const meta = preview.meta({
	component: ActivityLog,
	args: {
		workspaceSlug: "acme",
		state: { status: "ready", entries: ACTIVITY_ENTRIES, ...paging },
	},
});

/** Each line says who acted and when, and gives the reason when Hephaestus sent nothing or did not finish. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("list", { name: "Activity, newest first" })).getAllByRole(
			"listitem",
		);
		await expect(rows).toHaveLength(6);
		await expect(rows[0]).toHaveTextContent("Hephaestus did not finish");
		await expect(rows[0]).toHaveTextContent("The turn took too long.");
		// The server gives one word for the reader's message and for an answer to it.
		await expect(rows[1]).toHaveTextContent(/^Message/u);
		await expect(rows[2]).toHaveTextContent("Hephaestus sent no message");
		await expect(rows[3]).toHaveTextContent("Hephaestus sent a message");
		await expect(rows[4]).toHaveTextContent("You edited a message");
		await expect(rows[5]).toHaveTextContent("Hephaestus stopped");
		// A thread has no address of its own, so the last line has no link.
		const links = canvas.getAllByRole("link", { name: "Open conversation" });
		await expect(links).toHaveLength(5);
		await expect(rows[5]).not.toHaveTextContent("Open conversation");
		await expect(links[4]).toHaveAttribute(
			"href",
			expect.stringContaining("/w/acme/conversation?conversation=7b0c9f6e"),
		);
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", entries: [], ...paging } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity yet")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading activity…");
	},
});

export const CouldNotLoad = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: retry },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load your activity")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** The server reads forward from the oldest line, so the button over the list brings later lines. */
export const LaterActivity = meta.story({
	args: {
		state: { status: "ready", entries: ACTIVITY_ENTRIES, ...paging, hasMore: true },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /later activity/iu }));
		await expect(paging.onLoadMore).toHaveBeenCalled();
	},
});

/** The lines stay, and the page says that they may be old. */
export const CouldNotRefresh = meta.story({
	args: {
		state: {
			status: "ready",
			entries: ACTIVITY_ENTRIES,
			...paging,
			refreshFailure: { error: new Error("offline"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t refresh your activity")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(6);
	},
});

export const LongReasonOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			...paging,
			entries: [
				{
					position: 1,
					at: minutesBefore(4),
					kind: "quiet",
					source: "event",
					conversation: "main",
					reason:
						"Hephaestus is paused on this instance. An instance admin stopped it. Ask again later.",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/An instance admin stopped it/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});
