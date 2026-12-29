import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { daysAfter } from "@/stories/story-clock";

import { type DeliveredRecordsState, ExportDataSetting } from "./ExportDataSetting";

const deliveredRecords: DeliveredRecordsState = {
	status: "ready",
	items: [{ id: "11111111-1111-1111-1111-111111111111", expiresAt: daysAfter(2) }],
};

const meta = preview.meta({
	component: ExportDataSetting,
	parameters: { layout: "padded" },
	args: {
		state: "idle",
		downloading: false,
		onRequest: fn(),
		onDownload: fn(),
		delivered: { status: "ready", items: [] },
		onDownloadDelivered: fn(),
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

/** An instance admin delivered the records of the reader's access request. Only the reader downloads them. */
export const DeliveredRecords = meta.story({
	args: { delivered: deliveredRecords },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Records for your access request")).toBeVisible();
		await expect(canvas.getByText(/prepared these records for your request/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Download records" }));
		await expect(args.onDownloadDelivered).toHaveBeenCalledWith(
			"11111111-1111-1111-1111-111111111111",
		);
	},
});

export const DownloadingDeliveredRecords = meta.story({
	args: {
		delivered: deliveredRecords,
		downloadingDelivered: "11111111-1111-1111-1111-111111111111",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Download records" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Checking for delivered records shows nothing: most readers have none. */
export const DeliveredRecordsLoading = meta.story({
	args: { delivered: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Records for your access request")).toBeNull();
	},
});

const retryDeliveries = fn();

export const DeliveredRecordsError = meta.story({
	args: { delivered: { status: "error", onRetry: retryDeliveries } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("could not check");
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		await expect(retryDeliveries).toHaveBeenCalledOnce();
	},
});
