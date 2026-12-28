import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { visibleText } from "@/test/dom";
import {
	closedPublicIssue,
	draftingReport,
	heldReport,
	privateIssue,
	publicIssue,
	savedReport,
} from "./fixtures";
import { ReportStatusLine } from "./ReportStatusLine";

const meta = preview.meta({
	component: ReportStatusLine,
	args: { report: heldReport },
});

export const Default = meta.story();
export const ExactTime = meta.story({ args: { sentAt: "20 October 2026, 9:20 am" } });

/** Before it is filed, the line names only the one time the report has: when it was sent. */
export const Sent = meta.story({
	play: async ({ canvas }) => {
		await expect(visibleText(canvas.getByText(/^Sent/u))).toMatch(/^Sent .+ ago$/u);
	},
});

export const Drafting = meta.story({
	args: { report: draftingReport },
	play: async ({ canvas }) => {
		await expect(visibleText(canvas.getByText(/^Sent/u))).toMatch(/^Sent .+ ago$/u);
	},
});

export const SavedForAdmins = meta.story({
	args: { report: savedReport },
	play: async ({ canvas }) => {
		await expect(visibleText(canvas.getByText(/^Sent/u))).toMatch(/^Sent .+ ago$/u);
	},
});

/** A public issue is a link the reader can open. */
export const Filed = meta.story({
	args: { report: publicIssue },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /public issue #1234/u })).toHaveAttribute(
			"href",
			publicIssue.issueUrl,
		);
	},
});

/** A private issue the reporter cannot open is named, not linked. */
export const FiledPrivate = meta.story({
	args: { report: privateIssue },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Filed as a private issue$/u)).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

export const Closed = meta.story({
	args: { report: closedPublicIssue },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Closed as done$/u)).toBeVisible();
	},
});
