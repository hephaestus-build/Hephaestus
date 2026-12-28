import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ServerStorySilentMode } from "@/stories/ServerStoryParts";

import { NOW, story } from "#screenshot-story";
import { openServer, pilotServer, silentModeOff } from "@/stories/server-fixtures";
import { InstanceOverviewPage } from "./InstanceOverviewPage";

const onEngage = fn();
const silentMode = (engaged = false) => (
	<ServerStorySilentMode
		silentMode={{ ...silentModeOff, engaged, changedAt: NOW }}
		readerId={String(story.people.ines.id)}
		pending={false}
		onEngage={onEngage}
		onRelease={fn()}
	/>
);

const meta = preview.meta({
	component: InstanceOverviewPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		state: {
			status: "ready",
			overview: openServer,
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
		silentMode: silentMode(),
	},
});

export const AllWell = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs an admin")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /turn on silent mode/iu })).toBeVisible();
	},
});

export const RefusedConnection = meta.story({
	args: {
		state: {
			status: "ready",
			overview: pilotServer,
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show workspaces" })).toHaveAttribute(
			"href",
			"/admin/workspaces?health=refused",
		);
		await expect(canvas.getByText("Orbit Labs · Slack refused the connection")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open connection" })).toHaveAttribute(
			"href",
			"/admin/workspaces/1#integrations",
		);
		await expect(canvas.getByRole("link", { name: "Harbour Course" })).toHaveAttribute(
			"href",
			"/admin/workspaces/2#owner",
		);
		await expect(canvas.getByRole("link", { name: "Choose budgets" })).toHaveAttribute(
			"href",
			"/admin/workspaces?health=no-budget",
		);
	},
});

export const SilentModeOn = meta.story({
	args: { silentMode: silentMode(true) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /turn off silent mode/iu })).toBeVisible();
	},
});

export const OverviewFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the server overview")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /turn on silent mode/iu }));
		await userEvent.click(await screen.findByRole("button", { name: /^turn on silent mode$/iu }));
		await expect(onEngage).toHaveBeenCalledWith(undefined, expect.any(Function));
	},
});

export const PartCouldNotBeChecked = meta.story({
	args: {
		state: {
			status: "ready",
			overview: { ...pilotServer, email: undefined },
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not check email")).toBeVisible();
		await expect(canvas.queryByText("Nothing needs an admin")).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const OnAPhone = meta.story({
	...RefusedConnection.input,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const AtNight = meta.story({
	args: { silentMode: silentMode(true) },
	globals: { theme: "dark" },
});
