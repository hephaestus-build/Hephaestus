import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { RouteError } from "./RouteError";

/**
 * What a route shows when its `beforeLoad`, loader or component throws. The error's status picks the
 * state, and `PageError` owns how each one looks. An error with no status has an unknown cause, so
 * Retry is offered.
 */
const meta = preview.meta({
	component: RouteError,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { error: new Error("render failed") },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not load this page");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(alert).not.toHaveTextContent("render failed");
	},
});
