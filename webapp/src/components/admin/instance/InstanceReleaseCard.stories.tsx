import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectGenuinelyDisabled } from "@/test/controls";
import { visibleText } from "@/test/dom";

import type { ReleaseStatus } from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { daysBefore, hoursBefore, minutesAfter, minutesBefore } from "@/stories/story-clock";

import {
	InstanceReleaseCard,
	type InstanceReleaseCardState,
	type ReleaseCheckRequest,
} from "./InstanceReleaseCard";

const running = {
	version: "1.2.3",
	channel: "RELEASE",
	environment: "production",
	commit: "a".repeat(40),
	image: `ghcr.io/hephaestus-build/server@sha256:${"b".repeat(64)}`,
	roles: ["SERVER"],
} satisfies ReleaseStatus["running"];

const latest = {
	version: "1.3.0",
	publishedAt: daysBefore(3),
	notesUrl: "https://github.com/hephaestus-build/Hephaestus/releases/tag/v1.3.0",
	schemaMigrations: true,
} satisfies NonNullable<ReleaseStatus["latest"]>;

const onCheck = fn();
const IDLE_CHECK: ReleaseCheckRequest = { status: "idle" };

function ready(
	release: Partial<ReleaseStatus>,
	check: ReleaseCheckRequest = IDLE_CHECK,
	refreshFailure?: RefreshFailure,
): InstanceReleaseCardState {
	return {
		status: "ready",
		release: { running, status: "NEVER_CHECKED", history: [], ...release },
		refreshFailure,
		check,
		onCheck,
	};
}

const meta = preview.meta({
	component: InstanceReleaseCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { state: ready({}) },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not checked yet")).toBeVisible();
		await expect(canvas.getByText(/running in/iu)).toHaveTextContent("Running in production.");
		await expect(canvas.queryByRole("button", { name: "Show release history" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Check now" }));
		await expect(onCheck).toHaveBeenCalledOnce();
	},
});

export const UpToDate = meta.story({
	args: {
		state: ready({
			status: "CURRENT",
			lastAttempt: hoursBefore(2),
			lastSuccess: hoursBefore(2),
			nextCheck: minutesAfter(22 * 60),
			latest: { ...latest, version: "1.2.3", schemaMigrations: false },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Up to date")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /release notes/iu })).toBeNull();
	},
});

export const UpdateAvailable = meta.story({
	args: {
		state: ready({
			status: "UPDATE_AVAILABLE",
			lastAttempt: hoursBefore(1),
			lastSuccess: hoursBefore(1),
			nextCheck: minutesAfter(23 * 60),
			latest,
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Update available")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /release notes/iu })).toHaveAttribute(
			"href",
			latest.notesUrl,
		);
		await expect(canvas.getByText(/includes schema migrations/iu)).toBeVisible();
	},
});

export const UpdateAvailableWithoutMigrations = meta.story({
	args: {
		state: ready({
			status: "UPDATE_AVAILABLE",
			lastSuccess: hoursBefore(1),
			latest: { ...latest, schemaMigrations: false },
		}),
	},
});

export const UpdateAvailableMigrationsUnknown = meta.story({
	args: {
		state: ready({
			status: "UPDATE_AVAILABLE",
			lastSuccess: hoursBefore(1),
			latest: { ...latest, schemaMigrations: undefined },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/read the release notes/iu)).toBeVisible();
	},
});

export const CheckFailedAfterASuccess = meta.story({
	args: {
		state: ready({
			status: "FAILED",
			failure: "UNAVAILABLE",
			lastAttempt: minutesBefore(5),
			lastSuccess: daysBefore(2),
			nextCheck: minutesAfter(10),
			latest,
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Check failed")).toBeVisible();
		await expect(canvas.getByText(/found v1\.3\.0/u)).toBeVisible();
		await expect(canvas.queryByText("Update available")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Check now" })).toBeEnabled();
	},
});

export const RateLimited = meta.story({
	args: {
		state: ready({
			status: "FAILED",
			failure: "RATE_LIMITED",
			lastAttempt: minutesBefore(1),
			nextCheck: minutesAfter(45),
			retryUntil: minutesAfter(45),
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/rate-limited/u)).toBeVisible();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Check now" }));
	},
});

export const Checking = meta.story({
	args: { state: ready({}, { status: "pending" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const CheckRequestFailed = meta.story({
	args: { state: ready({}, { status: "error", error: new Error("Network Error") }) },
});

export const CommitBuild = meta.story({
	args: {
		state: ready({
			status: "NOT_APPLICABLE",
			running: { ...running, channel: "COMMIT", version: "c".repeat(40), commit: "c".repeat(40) },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not a release")).toBeVisible();
		await expect(canvas.getByText("commit ccccccc")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Check now" })).toBeNull();
	},
});

export const DevelopmentBuild = meta.story({
	args: {
		state: ready({
			status: "NOT_APPLICABLE",
			running: {
				version: "0.0.0-development",
				channel: "DEVELOPMENT",
				environment: "local",
				roles: ["SERVER"],
			},
		}),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show deployment identity" }));
		await expect(canvas.getAllByText("not reported")).toHaveLength(2);
		await expect(canvas.getByText("server")).toBeVisible();
	},
});

export const IdentityExpandedOnAPhone = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show deployment identity" }));
		await expect(canvas.getByText(running.image)).toBeVisible();
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(canvasElement.clientWidth);
	},
});

export const WithHistory = meta.story({
	args: {
		state: ready({
			status: "CURRENT",
			lastSuccess: hoursBefore(2),
			runningSince: daysBefore(3),
			history: [
				{ ...running, id: 3, revision: 3, startedAt: daysBefore(3) },
				{ ...running, id: 2, version: "1.3.0", revision: 2, startedAt: daysBefore(5) },
				{ ...running, id: 1, revision: 1, startedAt: daysBefore(20) },
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(visibleText(canvas.getByText(/running in/iu))).toBe(
			"Running in production, started 3 days ago.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Show release history" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await expect(canvas.getByText("v1.3.0")).toBeVisible();
		await expect(canvas.getByText("revision 2")).toBeVisible();
		await expect(
			canvas.getByText(/each rollout in production that a server read appears once/iu),
		).toBeVisible();
		await expect(canvas.queryByText(/an entry without a revision/iu)).toBeNull();
	},
});

export const HistoryOfServerStarts = meta.story({
	args: {
		state: ready({
			status: "CURRENT",
			lastSuccess: hoursBefore(2),
			runningSince: hoursBefore(1),
			history: [
				{ ...running, id: 5, startedAt: hoursBefore(1) },
				{ ...running, id: 4, version: "1.2.2", startedAt: daysBefore(2) },
			],
		}),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show release history" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await expect(canvas.queryByText(/^revision/iu)).toBeNull();
		await expect(canvas.getByText(/an entry without a revision is a server start/iu)).toBeVisible();
	},
});

export const ChecksDisabled = meta.story({
	args: { state: ready({ status: "DISABLED" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checks disabled")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Check now" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const Unavailable = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network Error"), onRetry: fn() },
	},
});

/** A refused read shows no release and offers no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/ask a workspace admin or instance admin/iu)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /retry/iu })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Check now" })).toBeNull();
	},
});

/** A failed refresh keeps the last release on screen and says it may be out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: ready({ status: "CURRENT", lastSuccess: hoursBefore(2) }, IDLE_CHECK, {
			error: { status: 503 },
			onRetry: fn(),
			pending: false,
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Release information may be out of date")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getByText("v1.2.3")).toBeVisible();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		state: ready({ status: "CURRENT", lastSuccess: hoursBefore(2) }, IDLE_CHECK, {
			error: { status: 503 },
			onRetry: fn(),
			pending: true,
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByText("v1.2.3")).toBeVisible();
	},
});

/** A newer server can name a status or a channel that this build does not know: the card says so. */
export const UnrecognizedStatusAndChannel = meta.story({
	args: {
		state: ready({
			status: "PAUSED",
			running: { ...running, channel: "NIGHTLY", version: "1.4.0-nightly.7" },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Unknown")[0]).toBeVisible();
		await expect(canvas.getAllByText(/does not recognize this value/u)[0]).toBeVisible();
		await expect(canvas.getByText("1.4.0-nightly.7")).toBeVisible();
	},
});

/** A failed check whose cause this build does not know still says that the check failed, and when. */
export const UnrecognizedFailure = meta.story({
	args: {
		state: ready({ status: "FAILED", failure: "TLS_REJECTED", lastAttempt: minutesBefore(5) }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The check failed/u)).toBeVisible();
	},
});
