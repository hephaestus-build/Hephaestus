import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import { SlackPreferencesSection } from "./SlackPreferencesSection";

/**
 * Each workspace has its own Slack preferences. Disconnecting a Slack account
 * leaves those preferences in place. Turning off message use deletes collected
 * messages and the observations and feedback about you that came from them.
 */
const meta = preview.meta({
	component: SlackPreferencesSection,
	parameters: {
		layout: "centered",
	},
	args: {
		state: { status: "ready", pending: false, onReload: fn() },
		onConnectSlack: fn(),
		onToggleChannelMessages: fn(),
		onRevokePersonalContext: fn(),
	},
});

const workspace = {
	workspaceSlug: "hephaestustest",
	workspaceName: "Hephaestus Test",
	slackTeamId: "T1",
	slackTeamName: "hephaestus-test",
	channelMessagesAllowed: true,
	activeMonitoredChannelCount: 2,
	personalContext: { granted: false, termsVersion: 1 },
	removed: false,
	slackAccountConnected: true,
	bindingRevision: "revision-1",
};

export const UnverifiedConnection = meta.story({
	args: {
		workspaces: [{ ...workspace, channelMessagesAllowed: false, bindingRevision: undefined }],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Use your channel messages" })).toHaveAttribute(
			"aria-readonly",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Reload preferences" }));
		await expect(args.state.status === "ready" && args.state.onReload).toHaveBeenCalledOnce();
	},
});

export const ReloadFailed = meta.story({
	args: {
		workspaces: [workspace],
		isSlackLinked: true,
		canConnectSlack: true,
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Use your channel messages" })).toBeChecked();
	},
});

export const ConnectionChanged = meta.story({
	args: {
		workspaces: [{ ...workspace, channelMessagesAllowed: false }],
		changedWorkspaceSlugs: new Set([workspace.workspaceSlug]),
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Your Slack change was not saved");
		await userEvent.click(canvas.getByRole("switch", { name: "Use your channel messages" }));
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith(
			workspace.workspaceSlug,
			true,
			workspace.bindingRevision,
		);
	},
});

/** If the workspace disappears after a rejected change, the section reports the error above the list. */
export const ConnectionChangedAndGone = meta.story({
	args: {
		workspaces: [workspace],
		changedWorkspaceSlugs: new Set(["former-workspace"]),
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"Your change was not saved. Check your Slack connection.",
		);
	},
});

/** After a connection change, wait for the latest preferences before enabling message use. You can still withdraw access. */
export const ConnectionChangedReloading = meta.story({
	args: {
		workspaces: [
			{
				...workspace,
				channelMessagesAllowed: false,
				bindingRevision: undefined,
				personalContext: {
					granted: true,
					grantedAt: daysBefore(4),
					termsVersion: 1,
				},
			},
		],
		changedWorkspaceSlugs: new Set([workspace.workspaceSlug]),
		updatingWorkspaceSlugs: new Set([workspace.workspaceSlug]),
		isSlackLinked: true,
		canConnectSlack: true,
		state: { status: "ready", pending: true, onReload: fn() },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Your Slack change was not saved");
		await expect(canvas.getByRole("button", { name: "Reloading…" })).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: "Use your channel messages" }));
		await expect(args.onToggleChannelMessages).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("switch", { name: /personal context/iu }));
		await expect(args.onRevokePersonalContext).toHaveBeenCalledWith("hephaestustest");
	},
});

/** Withdrawing access updates the row immediately. The row stays clear of errors while the preferences reload. */
export const PersonalContextWithdrawn = meta.story({
	args: {
		workspaces: [{ ...workspace, bindingRevision: undefined }],
		personalContextPendingSlugs: new Set([workspace.workspaceSlug]),
		isSlackLinked: true,
		canConnectSlack: true,
		state: { status: "ready", pending: true, onReload: fn() },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("switch", { name: /personal context/iu }),
		).not.toBeInTheDocument();
		await expect(canvas.queryByText("Check your Slack connection")).not.toBeInTheDocument();
	},
});

export const Linked = meta.story({
	args: {
		workspaces: [workspace],
		isSlackLinked: true,
		canConnectSlack: true,
	},
});

/** Access to personal context and permission to use channel messages are separate choices. */
export const PersonalContextOn = meta.story({
	args: {
		workspaces: [
			{
				...workspace,
				personalContext: {
					granted: true,
					grantedAt: daysBefore(4),
					termsVersion: 1,
				},
			},
		],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		const grant = canvas.getByRole("switch", {
			name: "Use my personal context in Slack DMs with hephaestus-test",
		});
		await expect(grant).toBeChecked();
		await expect(canvas.getByRole("switch", { name: "Use your channel messages" })).toBeVisible();
		await userEvent.click(grant);
		await expect(args.onRevokePersonalContext).toHaveBeenCalledWith("hephaestustest");
	},
});

/** Turning off message use deletes collected messages. The dialog asks for confirmation before deletion. */
export const ConfirmTurningOff = meta.story({
	args: {
		workspaces: [workspace],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: /use your channel messages/iu }));
		// Flipping the switch alone must not delete anything.
		await expect(args.onToggleChannelMessages).not.toHaveBeenCalled();

		const confirm = await screen.findByRole("button", { name: "Stop using and delete" });
		await userEvent.click(confirm);
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);
	},
});

/** After keyboard confirmation, focus returns to the switch and stays there while the change saves. */
export const TurnOffByKeyboard = meta.story({
	args: {
		workspaces: [workspace],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={{ allowed: true, saving: false }}>
			{({ allowed, saving }, set) => (
				<SlackPreferencesSection
					{...args}
					workspaces={[{ ...workspace, channelMessagesAllowed: allowed }]}
					updatingWorkspaceSlugs={new Set(saving ? [workspace.workspaceSlug] : [])}
					onToggleChannelMessages={(slug, next) => {
						args.onToggleChannelMessages(slug, next);
						set({ allowed, saving: true });
						// The route's answer: the saved value, read again a moment later.
						setTimeout(() => set({ allowed: next, saving: false }), 50);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		const messageUse = canvas.getByRole("switch", { name: "Use your channel messages" });
		messageUse.focus();
		await userEvent.keyboard(" ");
		const dialog = await screen.findByRole("alertdialog", {
			name: "Stop using your channel messages?",
		});
		await waitFor(async () =>
			expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveFocus(),
		);
		await userEvent.tab();
		await expect(
			within(dialog).getByRole("button", { name: "Stop using and delete" }),
		).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);

		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () => expect(messageUse).toHaveFocus());
		await waitFor(async () => expect(messageUse).not.toBeChecked());
		await expect(messageUse).toHaveFocus();
	},
});

/** Turning message use back on takes one action. */
export const MessageUseOff = meta.story({
	args: {
		workspaces: [{ ...workspace, channelMessagesAllowed: false }],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: /use your channel messages/iu }));
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith(
			"hephaestustest",
			true,
			workspace.bindingRevision,
		);
	},
});

/** Each switch waits for its own save. Other workspaces remain available. */
export const SavingTwoWorkspaces = meta.story({
	args: {
		workspaces: [
			workspace,
			{ ...workspace, workspaceSlug: "research", workspaceName: "Research", slackTeamId: "T2" },
			{ ...workspace, workspaceSlug: "teaching", workspaceName: "Teaching", slackTeamId: "T3" },
		],
		isSlackLinked: true,
		canConnectSlack: true,
		updatingWorkspaceSlugs: new Set(["hephaestustest", "research"]),
	},
	play: async ({ canvas }) => {
		const channelMessages = (workspaceName: string) =>
			within(canvas.getByRole("group", { name: `${workspaceName} Slack preferences` })).getByRole(
				"switch",
				{ name: "Use your channel messages" },
			);
		// Pending, not disabled: a saving switch is read-only and keeps its place in the tab order.
		for (const saving of ["Hephaestus Test", "Research"]) {
			await expect(channelMessages(saving)).toHaveAttribute("aria-readonly", "true");
			await expect(channelMessages(saving)).toHaveAttribute("aria-busy", "true");
			await expect(channelMessages(saving)).not.toHaveAttribute("aria-disabled", "true");
		}
		await expect(channelMessages("Teaching")).not.toHaveAttribute("aria-readonly", "true");
		await expect(channelMessages("Teaching")).not.toHaveAttribute("aria-busy", "true");
	},
});

const disconnected = { ...workspace, slackAccountConnected: false };

/** Disconnecting Slack leaves the existing choice in place. You can still stop message use and delete the collected data. */
export const DisconnectedMessageUseOn = meta.story({
	args: {
		workspaces: [{ ...disconnected, personalContext: { granted: true, termsVersion: 1 } }],
		isSlackLinked: false,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Slack is not connected")).toBeVisible();
		await expect(canvas.getByText("Slack not connected")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: /use my personal context/iu }));
		await expect(args.onRevokePersonalContext).toHaveBeenCalledWith("hephaestustest");

		await userEvent.click(canvas.getByRole("switch", { name: "Use your channel messages" }));
		const dialog = await screen.findByRole("alertdialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop using and delete" }));
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);
	},
});

/** Reconnect your Slack account before you turn message use back on. */
export const DisconnectedMessageUseOff = meta.story({
	args: {
		workspaces: [{ ...disconnected, channelMessagesAllowed: false }],
		isSlackLinked: false,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		const messageUse = canvas.getByRole("switch", { name: "Use your channel messages" });
		await expect(messageUse).toHaveAttribute("aria-readonly", "true");
		// The field also lends the switch its general description, so the reason is one part of it.
		await expect(messageUse).toHaveAccessibleDescription(
			/Reconnect Slack to turn this setting on\./u,
		);

		await userEvent.click(messageUse);
		await expect(args.onToggleChannelMessages).not.toHaveBeenCalled();
		await expect(messageUse).not.toBeChecked();
	},
});

/** After someone removes the Slack app, you can still delete collected messages by turning off message use. */
export const AppRemovedMessageUseOn = meta.story({
	args: {
		workspaces: [
			{
				...workspace,
				removed: true,
				bindingRevision: undefined,
				activeMonitoredChannelCount: 0,
			},
		],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Slack removed")).toBeVisible();
		await expect(canvas.queryByText("Check your Slack connection")).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("switch", { name: "Use your channel messages" }));
		const dialog = await screen.findByRole("alertdialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop using and delete" }));
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);
	},
});

/** A workspace admin must reconnect Slack before you can turn message use back on. */
export const AppRemovedMessageUseOff = meta.story({
	args: {
		workspaces: [
			{
				...workspace,
				removed: true,
				bindingRevision: undefined,
				channelMessagesAllowed: false,
				activeMonitoredChannelCount: 0,
			},
		],
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		const messageUse = canvas.getByRole("switch", { name: "Use your channel messages" });
		await expect(messageUse).toHaveAccessibleDescription(
			/Ask a workspace admin to reconnect Slack/u,
		);
		await userEvent.click(messageUse);
		await expect(args.onToggleChannelMessages).not.toHaveBeenCalled();
	},
});

export const NotLinked = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: false,
		canConnectSlack: true,
	},
});

export const ConnectedWithoutWorkspace = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
	},
});

/** Placeholders reserve space for preferences while the connection status loads. */
export const Loading = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
		state: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Slack" })).toBeVisible();
		await expect(
			canvas.getByText(/choose whether Hephaestus can review your messages/iu),
		).toBeVisible();
		await expect(canvas.getByRole("group", { name: "Loading Slack preferences" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("switch")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("heading", { level: 3 })).toBeNull();
		await expect(canvas.queryByText(/connected|not available|message use/iu)).toBeNull();
	},
});

/** The story fixes the page width at 320 pixels to check that placeholders fit inside the settings page gutters. */
export const PhoneLoading = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
		state: { status: "loading" },
	},
	decorators: [
		(Story) => (
			<StandardPageSurface
				role="region"
				aria-label="Settings on a phone"
				className="w-80 max-w-full"
			>
				<Story />
			</StandardPageSurface>
		),
	],
	play: async ({ canvas }) => {
		// The page is 320px wide, or the whole canvas where that is narrower.
		const page = canvas.getByRole("region", { name: "Settings on a phone" });
		await expect(page.getBoundingClientRect().width).toBe(
			Math.min(320, document.documentElement.clientWidth),
		);
		await expectNoPageOverflow();
		await expect(page.scrollWidth).toBeLessThanOrEqual(page.clientWidth);

		// A page-wide check cannot see a row that spills out of the placeholder itself.
		const loading = canvas.getByRole("group", { name: "Loading Slack preferences" });
		await expect(loading).toHaveAttribute("aria-busy", "true");
		await expect(loading.scrollWidth).toBeLessThanOrEqual(loading.clientWidth);

		const box = loading.getBoundingClientRect();
		const style = getComputedStyle(loading);
		const contentLeft = box.left + loading.clientLeft + Number.parseFloat(style.paddingLeft);
		const contentRight =
			box.left + loading.clientLeft + loading.clientWidth - Number.parseFloat(style.paddingRight);
		const skeletons = [...loading.querySelectorAll<HTMLElement>('[data-slot="skeleton"]')];
		await expect(skeletons.length).toBeGreaterThan(0);
		for (const skeleton of skeletons) {
			const { left, right } = skeleton.getBoundingClientRect();
			await expect(left).toBeGreaterThanOrEqual(contentLeft);
			await expect(right).toBeLessThanOrEqual(contentRight);
		}
	},
});

/** If Slack preferences fail to load, retry from the alert. */
export const ErrorState = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
		state: {
			status: "error",
			error: { detail: "Slack is not responding." },
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(/could not load your slack preferences/iu);
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalled();
	},
});
