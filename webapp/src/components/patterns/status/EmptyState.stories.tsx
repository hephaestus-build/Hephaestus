import { HistoryIcon, SearchXIcon } from "lucide-react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { EmptyState } from "./EmptyState";

const clearFilters = fn();

/** An empty page has a heading. A result inside a named section can use the same layout without adding a heading. */
const meta = preview.meta({
	component: EmptyState,
	parameters: {
		layout: "centered",
	},
	args: {
		icon: <HistoryIcon aria-hidden />,
		title: "No syncs yet",
		headingLevel: 2,
		description:
			"You’ll see the first sync here, along with automatic checks for changes and any syncs you start.",
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No syncs yet" })).toBeVisible();
	},
});

export const WithAction = meta.story({
	args: {
		icon: <SearchXIcon aria-hidden />,
		title: "No events match your filters",
		description: undefined,
		action: (
			<Button variant="outline" onClick={clearFilters}>
				Clear filters
			</Button>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const action = canvas.getByRole("button", { name: "Clear filters" });
		await userEvent.click(action);
		await expect(clearFilters).toHaveBeenCalledOnce();
		await expect(action.closest('[data-slot="empty-content"]')).not.toBeNull();
	},
});

/** A search inside an existing panel needs no second border or duplicate heading. */
export const InsidePanel = meta.story({
	args: {
		icon: undefined,
		title: "No one matches your search",
		description: "Try a different name.",
		headingLevel: undefined,
		variant: "plain",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No one matches your search")).toBeVisible();
		await expect(canvas.queryByRole("heading")).toBeNull();
		await expect(
			canvas.getByText("Try a different name.").closest('[data-slot="empty"]'),
		).toHaveAttribute("data-variant", "plain");
	},
});

export const LongDescription = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		className: "w-64",
		title: "No integrations to require",
		description:
			"Connect Slack or Outline under Integrations. If an integration is active but still unavailable here, ask your instance admin to allow connecting accounts for it.",
		action: <Button>Open integrations</Button>,
	},
	play: async ({ canvas }) => {
		const action = canvas.getByRole("button", { name: "Open integrations" });
		const panel = action.closest('[data-slot="empty"]');
		if (!panel) {
			throw new Error("Empty state panel is missing");
		}
		await expect(action.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			panel.getBoundingClientRect().bottom,
		);
	},
});
