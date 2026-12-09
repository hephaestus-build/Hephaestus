import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { HostGrant } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { minutesAfter, minutesBefore } from "@/stories/story-clock";

import { HostGrantsSection, type HostGrantsState } from "./HostGrantsSection";

const figjam: HostGrant = {
	grantId: "grant-figjam",
	hostKind: "FIGJAM",
	team: { id: "team-maple", name: "Team Maple" },
	workspace: { name: "Project Week", slug: "project-week" },
	issuedAt: minutesBefore(12),
	expiresAt: minutesAfter(48),
};

const grants: HostGrant[] = [
	figjam,
	{
		grantId: "grant-apollon",
		hostKind: "APOLLON",
		team: { id: "team-birch", name: "Team Birch with a long name that a narrow row must cut" },
		workspace: { name: "Software Engineering Essentials, winter term", slug: "see-winter" },
		issuedAt: minutesBefore(50),
		expiresAt: minutesAfter(10),
	},
];

type ReadyGrants = Extract<HostGrantsState, { status: "ready" }>;

/** The route's part: a revoke runs, then the list is read again without the grant that ended. */
function GrantsThatEnd({ state }: { state: ReadyGrants }) {
	return (
		<Stateful initial={state}>
			{(current, set) => (
				<HostGrantsSection
					state={{
						...current,
						onRevoke: (grantId) => {
							state.onRevoke(grantId);
							set({ ...current, revokingIds: new Set([...current.revokingIds, grantId]) });
							setTimeout(() => {
								set({
									...current,
									revokingIds: new Set<string>(),
									grants: current.grants.filter((grant) => grant.grantId !== grantId),
								});
							}, 50);
						},
					}}
				/>
			)}
		</Stateful>
	);
}

const onRevoke = fn();

const meta = preview.meta({
	component: HostGrantsSection,
	parameters: { layout: "centered" },
	args: { state: { status: "ready", grants, revokingIds: new Set<string>(), onRevoke } },
	tags: ["autodocs"],
});

/** Two editors, each with its team project, workspace and end time. Revoke ends one. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Connected editors" });
		const row = within(list).getByRole("listitem", {
			name: "Figma plugin in FigJam for Team Maple",
		});
		await expect(within(row).getByText(/Project Week · connected/u)).toBeVisible();
		await userEvent.click(within(row).getByRole("button", { name: /^Revoke/u }));
		await expect(onRevoke).toHaveBeenCalledWith("grant-figjam");
	},
});

/** One editor revoked from the keyboard: when its row leaves, focus goes to the heading. */
export const RevokeByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: () => (
		<GrantsThatEnd state={{ status: "ready", grants, revokingIds: new Set<string>(), onRevoke }} />
	),
	play: async ({ canvas, userEvent }) => {
		const revoke = canvas.getByRole("button", {
			name: "Revoke Figma plugin in FigJam for Team Maple",
		});
		revoke.focus();
		await userEvent.keyboard("{Enter}");
		await expect(onRevoke).toHaveBeenCalledWith("grant-figjam");
		await waitFor(async () =>
			expect(
				canvas.queryByRole("listitem", { name: "Figma plugin in FigJam for Team Maple" }),
			).toBeNull(),
		);
		await expect(canvas.getByRole("heading", { name: "Connected editors" })).toHaveFocus();
	},
});

/** Only the grant being revoked waits; the other row stays actionable. */
export const Revoking = meta.story({
	args: { state: { status: "ready", grants, revokingIds: new Set(["grant-figjam"]), onRevoke } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		).toHaveAttribute("aria-disabled", "true");
		await expect(canvas.getByRole("button", { name: /^Revoke Apollon editor/u })).toBeEnabled();
	},
});

/** A grant that ended while the page was open has nothing left to revoke. */
export const Ended = meta.story({
	args: {
		state: {
			status: "ready",
			grants: [{ ...figjam, issuedAt: minutesBefore(61), expiresAt: minutesBefore(1) }],
			revokingIds: new Set<string>(),
			onRevoke,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/ended at/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Revoke/u })).toBeNull();
	},
});

/** Empty: no editor is connected. */
export const Empty = meta.story({
	args: { state: { status: "ready", grants: [], revokingIds: new Set<string>(), onRevoke } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No editor is connected.")).toBeVisible();
	},
});

/** Loading. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading connected editors…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** A later read failed: the last list stays, with the failure and a retry above it. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			grants,
			revokingIds: new Set<string>(),
			onRevoke,
			refreshError: { error: new Error("Network error"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh your connected editors")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
	},
});

/** Error: the list did not load. */
export const LoadError = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network error"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your connected editors")).toBeVisible();
	},
});

/**
 * A narrow screen cuts a long team name, wraps the times, and keeps Revoke in reach. The padded layout gives the section
 * the screen's width, as the Settings page does; the centered layout would let it grow past the screen.
 */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "padded", chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByRole("button", { name: /^Revoke Apollon editor/u })).toBeVisible();
		await expect(canvas.getAllByText(/ends at/u)[1]).toBeVisible();
	},
});
