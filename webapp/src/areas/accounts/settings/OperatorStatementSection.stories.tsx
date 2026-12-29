import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { OperatorStatementSection } from "./OperatorStatementSection";

const meta = preview.meta({
	component: OperatorStatementSection,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			statement: {
				name: "Example University",
				statementUrl: "https://example.org/operator",
				supportResources: "Talk to the student counselling service: https://example.org/help",
			},
		},
	},
});

export const Filled = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Read their statement/u })).toHaveAttribute(
			"href",
			"https://example.org/operator",
		);
		await expect(canvas.getByRole("link", { name: /example\.org\/help/u })).toBeVisible();
	},
});

/** Only the name is set. */
export const NameOnly = meta.story({
	args: {
		state: {
			status: "ready",
			statement: { name: "Example University" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Example University/u)).toBeVisible();
	},
});

/** Nothing set: the section says so. */
export const Empty = meta.story({
	args: { state: { status: "ready", statement: {} } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("No operator details are available for this server."),
		).toBeVisible();
		await expect(canvas.getByText("No support resources are set for this server.")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const Failed = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 503 }, onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalled();
		}
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});
