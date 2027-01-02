import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ExportDataSetting } from "./ExportDataSetting";

const meta = preview.meta({
	component: ExportDataSetting,
	parameters: { layout: "padded" },
	args: {
		state: "idle",
		downloading: false,
		onRequest: fn(),
		onDownload: fn(),
	},
});

/** No export asked for yet. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// In the page before the request, so a screen reader announces each step of the export.
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
		await expect(canvas.getByRole("button", { name: "Export data" })).toHaveAttribute(
			"data-agent-confirm",
			"Starts an export of your personal data, which you can then download.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Export data" }));
		await expect(args.onRequest).toHaveBeenCalledOnce();
	},
});

/** The request is on its way to the server. */
export const RequestingExport = meta.story({
	args: { state: "requesting" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Requesting export…");
		await expect(canvas.getByRole("button", { name: "Requesting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The server prepares the export; the page reads its status every two seconds. */
export const PreparingExport = meta.story({
	args: { state: "preparing" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/preparing your export/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Preparing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The export is ready: Download saves it as a JSON file. */
export const ExportReady = meta.story({
	args: { state: "ready" },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Download" }));
		await expect(args.onDownload).toHaveBeenCalledOnce();
	},
});

export const Downloading = meta.story({
	args: { state: "ready", downloading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Downloading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The server still works on the export after three minutes: the page stops waiting. */
export const ExportStalled = meta.story({
	args: { state: "stalled" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/taking longer than expected/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Export again" })).toBeEnabled();
	},
});

/** The server could not prepare the export, or it expired. */
export const ExportFailed = meta.story({
	args: { state: "failed" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/could not prepare your export/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Export again" })).toBeEnabled();
	},
});
