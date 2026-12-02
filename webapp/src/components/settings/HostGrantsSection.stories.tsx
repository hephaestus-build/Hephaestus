import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, userEvent, within } from "storybook/test";

import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesAfter, minutesBefore } from "@/stories/story-clock";

import { HostGrantsSection, type HostGrantView } from "./HostGrantsSection";

const figjam: HostGrantView = {
	grantId: "grant-figjam",
	hostKind: "FIGJAM",
	teamName: "Team Maple",
	workspaceName: "Project Week",
	issuedAt: minutesBefore(12),
	expiresAt: minutesAfter(48),
};

const grants: HostGrantView[] = [
	figjam,
	{
		grantId: "grant-apollon",
		hostKind: "APOLLON",
		teamName: "Team Birch with a long name that a narrow row must cut",
		workspaceName: "Software Engineering Essentials, winter term",
		issuedAt: minutesBefore(50),
		expiresAt: minutesAfter(10),
	},
];

const onRevoke = fn();

const meta = {
	component: HostGrantsSection,
	parameters: { layout: "centered" },
	args: { state: { status: "ready", grants, revokingId: null, onRevoke } },
	tags: ["autodocs"],
} satisfies Meta<typeof HostGrantsSection>;

export default meta;
type Story = StoryObj<typeof meta>;

/** Two editors, each with its team project, workspace and end time. Revoke ends one. */
export const Default: Story = {
	play: async ({ canvas }) => {
		const row = canvas.getByRole("listitem", { name: "Figma plugin in FigJam for Team Maple" });
		await expect(within(row).getByText(/Project Week · connected/u)).toBeVisible();
		await userEvent.click(within(row).getByRole("button", { name: /^Revoke/u }));
		await expect(onRevoke).toHaveBeenCalledWith("grant-figjam");
	},
};

/** Only the grant being revoked waits; the other row stays actionable. */
export const Revoking: Story = {
	args: { state: { status: "ready", grants, revokingId: "grant-figjam", onRevoke } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Revoke Figma plugin in FigJam for Team Maple" }),
		).toHaveAttribute("aria-disabled", "true");
		await expect(canvas.getByRole("button", { name: /^Revoke Apollon editor/u })).toBeEnabled();
	},
};

/** A grant that ended while the page was open has nothing left to revoke. */
export const Ended: Story = {
	args: {
		state: {
			status: "ready",
			grants: [{ ...figjam, issuedAt: minutesBefore(61), expiresAt: minutesBefore(1) }],
			revokingId: null,
			onRevoke,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/ended at/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Revoke/u })).toBeNull();
	},
};

/** Empty: no editor is connected. */
export const Empty: Story = {
	args: { state: { status: "ready", grants: [], revokingId: null, onRevoke } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No editor is connected.")).toBeVisible();
	},
};

/** Loading. */
export const Loading: Story = {
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading connected editors…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
};

/** Error: the list did not load. */
export const LoadError: Story = {
	args: { state: { status: "error", error: new Error("Network error"), onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your connected editors")).toBeVisible();
	},
};

/**
 * A narrow screen cuts a long team name, wraps the times, and keeps Revoke in reach. The padded layout gives the section
 * the screen's width, as the Settings page does; the centered layout would let it grow past the screen.
 */
export const Narrow: Story = {
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "padded", chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByRole("button", { name: /^Revoke Apollon editor/u })).toBeVisible();
		await expect(canvas.getAllByText(/ends at/u)[1]).toBeVisible();
	},
};
