import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { daysBefore } from "@/stories/story-clock";

import { ClaimCurrentnessBadge } from "./ClaimCurrentness";

const CAPTURED_AT = daysBefore(3);

const meta = preview.meta({
	component: ClaimCurrentnessBadge,
	args: {
		freshness: { currentness: "STALE", unverifiableReason: null, capturedAt: CAPTURED_AT },
	},
	parameters: { layout: "centered" },
});

export const Stale = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Historical check")).toBeVisible();
	},
});

/** The record of what the review read is missing or comes from an earlier review version: no time is known. */
export const RecordMissing = meta.story({
	args: {
		freshness: {
			currentness: "UNVERIFIABLE",
			unverifiableReason: "RECORD_MISSING",
			capturedAt: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unverified check")).toBeVisible();
	},
});

/** The record is there, but the current work could not be read on this server now. */
export const WorkUnreadable = meta.story({
	args: {
		freshness: {
			currentness: "UNVERIFIABLE",
			unverifiableReason: "WORK_UNREADABLE",
			capturedAt: CAPTURED_AT,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Cannot verify now")).toBeVisible();
	},
});

/** A current check needs no badge: only a check that no longer holds says so. */
export const Current = meta.story({
	args: {
		freshness: { currentness: "CURRENT", unverifiableReason: null, capturedAt: CAPTURED_AT },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByText(/^(?:Historical|Unverified) check$|^Cannot verify now$/u),
		).toBeNull();
	},
});
