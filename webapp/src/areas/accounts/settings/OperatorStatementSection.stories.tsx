import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { OperatorStatementSection } from "./OperatorStatementSection";

const PROMISE = "Your employer sees nothing about you.";

const meta = preview.meta({
	component: OperatorStatementSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			statement: {
				name: "Example University",
				statementUrl: "https://example.org/operator",
				notEmployer: true,
				supportResources: "Talk to the student counselling service: https://example.org/help",
			},
		},
	},
});

/** The operator declared that it is not the employer, so the promise shows. */
export const NotTheEmployer = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Your employer sees nothing about you/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Read their statement/u })).toHaveAttribute(
			"href",
			"https://example.org/operator",
		);
		await expect(canvas.getByRole("link", { name: /example\.org\/help/u })).toBeVisible();
	},
});

/** Without the declaration there is no promise about the employer. */
export const NoDeclaration = meta.story({
	args: {
		state: {
			status: "ready",
			statement: { name: "Example University", notEmployer: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Example University/u)).toBeVisible();
		await expect(canvas.queryByText(PROMISE, { exact: false })).toBeNull();
	},
});

/** Nothing set: the section says so. */
export const Empty = meta.story({
	args: { state: { status: "ready", statement: { notEmployer: false } } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The people who run this server have not said who they are."),
		).toBeVisible();
		await expect(canvas.getByText("No support resources are set for this server.")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(PROMISE, { exact: false })).toBeNull();
	},
});

/** A read that fails makes no promise and offers Retry. */
export const Failed = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 503 }, onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByText(PROMISE, { exact: false })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalled();
		}
	},
});

/** A server that does not know the route yet, during an upgrade, makes no promise either. */
export const NotYetOnTheServer = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 404 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(PROMISE, { exact: false })).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Who runs this server" })).toBeVisible();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});
