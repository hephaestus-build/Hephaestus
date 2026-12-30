import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { expectDismissed } from "@/stories/overlay";
import ReadingList from "@/stories/ReadingList";
import source from "@/stories/ReadingList.tsx?raw";
import { expectNoPageOverflow } from "@/stories/reflow";

const ready = {
	status: "ready",
	refreshing: false,
	entries: [
		{
			id: "picnic",
			kind: "Document",
			title: "Picnic checklist",
			author: "Maya Chen",
			text: "Bring a blanket, water and a picnic basket.",
		},
		{
			id: "meeting",
			kind: "Conversation",
			title: "Meeting place",
			author: "Alex Morgan",
			messages: ["Alex: Which entrance should we use?", "Maya: Let’s meet at the north gate."],
		},
	],
} as const;

const meta = preview.meta({
	component: ReadingList,
	args: { state: ready },
	parameters: { layout: "fullscreen", docs: { source: { code: source, language: "tsx" } } },
});

/** Search for a conversation. Press Enter on Open. Escape returns focus to the same entry. */
export const Browse = meta.story({
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox");
		await userEvent.type(search, "gatehouse");
		await expect(canvas.getByText("No matches")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear" }));
		await userEvent.type(search, "alex");
		await expect(canvas.getByText("1 entry matches your filters.")).toBeVisible();
		const open = canvas.getByRole("button", { name: "Open Meeting place" });
		open.focus();
		await userEvent.keyboard("{Enter}");
		await expect(await screen.findByRole("dialog", { name: "Meeting place" })).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await waitFor(async () => expect(open).toHaveFocus());
		await expect(search).toHaveValue("alex");
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Refreshing = meta.story({
	args: { state: { ...ready, refreshing: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Results", busy: true })).toBeVisible();
		await expect(canvas.getByText("Picnic checklist")).toBeVisible();
	},
});
export const Empty = meta.story({ args: { state: { ...ready, entries: [] } } });
const retry = fn();
export const ErrorState = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
export const Narrow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
