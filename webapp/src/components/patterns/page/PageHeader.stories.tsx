import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "./PageHeader";

const meta = preview.meta({
	component: PageHeader,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		title: "Workspace settings",
		description: "Choose which features workspace members can use.",
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const title = canvas.getByRole("heading", { level: 1 });
		const description = canvas.getByText("Choose which features workspace members can use.");
		await expect(getComputedStyle(title).fontFamily).toBe(getComputedStyle(description).fontFamily);
	},
});

export const WithAction = meta.story({
	args: {
		actions: <Button variant="outline">Manage access</Button>,
	},
});

export const LongContent = meta.story({
	args: {
		back: <PageBack parent={{ path: "/", name: "Workspace settings" }} />,
		title: "Practice review settings for a workspace with a long display name",
		description:
			"Review changes to hephaestus-build/workspace_practice_release_comparison_with_uninterrupted_identifiers_for_the_catalog.",
		actions: <Button variant="outline">Manage review access</Button>,
	},
	parameters: {
		chromatic: { viewports: [320, 768, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const back = canvas
			.getByRole("link", { name: "Back to Workspace settings" })
			.getBoundingClientRect();
		const title = canvas.getByRole("heading", { level: 1 }).getBoundingClientRect();
		const summary = canvas.getByText(/^Review changes/u).getBoundingClientRect();
		const action = canvas
			.getByRole("button", { name: "Manage review access" })
			.getBoundingClientRect();
		await expect(back.bottom).toBeLessThan(title.top);
		await expect(title.left).toBe(summary.left);
		await expect(action.top).toBeGreaterThan(summary.bottom);
	},
});
