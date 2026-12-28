import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { AuthEventView } from "@/api/types.gen";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

import { RecentAuthActivityCard } from "./RecentAuthActivityCard";

const events: AuthEventView[] = [
	{
		id: 1,
		elevatedViaInstanceAdmin: false,
		eventType: "LOGIN",
		result: "SUCCESS",
		occurredAt: minutesBefore(5),
		account: { id: 7, displayName: "Ada Lovelace" },
		accountId: 7,
	},
	{
		id: 2,
		elevatedViaInstanceAdmin: false,
		eventType: "LOGIN_FAILED",
		result: "FAILURE",
		failureReason: "invalid_grant",
		occurredAt: minutesBefore(20),
		accountId: 12,
	},
	{
		id: 3,
		elevatedViaInstanceAdmin: false,
		eventType: "IMPERSONATION_BEGIN",
		result: "SUCCESS",
		occurredAt: hoursBefore(3),
		account: { id: 7, displayName: "Ada Lovelace" },
		accountId: 7,
		actor: { id: 1, displayName: "Instance Admin" },
		actingAccountId: 1,
	},
	{
		id: 4,
		elevatedViaInstanceAdmin: false,
		eventType: "APP_ROLE_CHANGED",
		result: "SUCCESS",
		occurredAt: hoursBefore(26),
		account: { id: 12, displayName: "Grace Hopper" },
		accountId: 12,
	},
];

const meta = preview.meta({
	component: RecentAuthActivityCard,
	parameters: { layout: "padded" },
	args: { state: { status: "ready", events } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("Failed sign-in");
		await expect(canvas.getByRole("link", { name: "View audit log" })).toHaveAttribute(
			"href",
			"/admin/settings/audit?tab=signins",
		);
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", events: [] } },
	play: async ({ canvas }) => {
		canvas.getByText(/no activity yet/iu);
	},
});

export const Unavailable = meta.story({
	args: { state: { status: "ready", events: [] }, unavailable: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not check recent account activity")).toBeVisible();
		await expect(canvas.queryByText("No activity yet")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const LoadFailed = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		// The failure must not read as "no activity"; a 5xx is retryable so the affordance shows.
		await expect(canvas.queryByText(/no activity yet/iu)).not.toBeInTheDocument();
		canvas.getByRole("button", { name: /retry/iu });
	},
});

/** A 403 cannot be retried into success, so the alert must not offer a button that always fails. */
export const Forbidden = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});
