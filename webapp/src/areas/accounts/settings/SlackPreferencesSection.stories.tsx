import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import { SLACK_PERSONAL_CONTEXT_TERMS_VERSION } from "./SlackPersonalContextField";
import { SlackPreferencesSection } from "./SlackPreferencesSection";

const meta = preview.meta({
	component: SlackPreferencesSection,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	args: {
		pending: false,
		onConnectSlack: fn(),
		onToggleChannelMessages: fn(),
		onGrantPersonalContext: fn(),
		onRevokePersonalContext: fn(),
		onRetry: fn(),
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
		await expect(canvas.getByRole("switch", { name: /personal context/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Reload preferences" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

export const ReloadFailed = meta.story({
	args: {
		workspaces: [workspace],
		isSlackLinked: true,
		canConnectSlack: true,
		isError: true,
		error: { status: 503 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: /personal context/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("switch", { name: "Use your channel messages" })).toBeChecked();
	},
});

export const ConnectionChanged = meta.story({
	args: {
		workspaces: [workspace],
		changedWorkspaceSlugs: new Set([workspace.workspaceSlug]),
		isSlackLinked: true,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Your Slack change was not saved");
		await expect(args.onGrantPersonalContext).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("switch", { name: /personal context/iu }));
		await expect(args.onGrantPersonalContext).toHaveBeenCalledWith(
			workspace.workspaceSlug,
			SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
			workspace.bindingRevision,
		);
	},
});

/** The read after a rejected choice no longer lists that workspace, so no row can report it. */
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

/**
 * A choice was rejected because Slack changed, and the preferences are being read again. Neither
 * choice can be turned on until that read returns, and a grant the person holds can still be withdrawn.
 */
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
					termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
				},
			},
		],
		changedWorkspaceSlugs: new Set([workspace.workspaceSlug]),
		updatingWorkspaceSlugs: new Set([workspace.workspaceSlug]),
		isSlackLinked: true,
		canConnectSlack: true,
		pending: true,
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

/**
 * A withdrawn grant shows as off at once. While its read is out nothing is wrong yet, so the row does
 * not ask the person to check their connection.
 */
export const PersonalContextWithdrawn = meta.story({
	args: {
		workspaces: [{ ...workspace, bindingRevision: undefined }],
		personalContextPendingSlugs: new Set([workspace.workspaceSlug]),
		isSlackLinked: true,
		canConnectSlack: true,
		pending: true,
	},
	play: async ({ canvas }) => {
		const grant = canvas.getByRole("switch", { name: /personal context/iu });
		await expect(grant).not.toBeChecked();
		await expect(grant).toHaveAttribute("aria-disabled", "true");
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

/**
 * The person holds a personal-context grant in an active workspace: the row shows it on, with the
 * channel-message switch beside it, and turning it off is one action.
 */
export const PersonalContextOn = meta.story({
	args: {
		workspaces: [
			{
				...workspace,
				personalContext: {
					granted: true,
					grantedAt: daysBefore(4),
					termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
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

/**
 * Turning message use OFF deletes already-collected channel messages, so the switch cannot do it
 * alone — the OFF transition is gated by a destructive confirmation. Turning it ON stays instant.
 */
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

/**
 * Turning message use off from the keyboard. The confirmation closes at once, and focus goes back to
 * the switch, which stays focusable while the change is saved: it is pending, not disabled.
 */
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

/** Message use already off — switching it back ON is not destructive, so it fires immediately. */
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

/**
 * Two workspaces save at once. Each switch stays held until its own save finishes, and a workspace
 * with no save in progress stays available.
 */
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

/**
 * The person disconnected Slack, and their messages are still in use: the row stays, and turning
 * message use off asks first, as it does while Slack is connected.
 */
export const DisconnectedMessageUseOn = meta.story({
	args: {
		workspaces: [disconnected],
		isSlackLinked: false,
		canConnectSlack: true,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Slack is not connected")).toBeVisible();
		await expect(canvas.getByText("Slack not connected")).toBeVisible();
		await expect(
			canvas.queryByRole("switch", { name: /use my personal context/iu }),
		).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("switch", { name: "Use your channel messages" }));
		const dialog = await screen.findByRole("alertdialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop using and delete" }));
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);
	},
});

/**
 * The person disconnected Slack and turned message use off: turning it on is not offered until they
 * connect Slack again.
 */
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
			/Connect Slack again to allow your channel messages\./u,
		);

		await userEvent.click(messageUse);
		await expect(args.onToggleChannelMessages).not.toHaveBeenCalled();
		await expect(messageUse).not.toBeChecked();
	},
});

/**
 * Someone removed the Hephaestus app in Slack, and the workspace still stores the data. The person can
 * turn message use off, which erases their messages now.
 */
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
		await expect(
			canvas.queryByRole("switch", { name: /use my personal context/iu }),
		).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("switch", { name: "Use your channel messages" }));
		const dialog = await screen.findByRole("alertdialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop using and delete" }));
		await expect(args.onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);
	},
});

/** Message use stays off until an admin of the workspace connects Slack again. */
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
			/An admin of this workspace must connect Slack again/u,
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

/**
 * The preferences in the shape they load into, under the section's own heading. Nothing is claimed
 * about the connection or any workspace until they arrive.
 */
export const Loading = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
		loading: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Slack" })).toBeVisible();
		await expect(
			canvas.getByText(/choose whether Hephaestus can use your messages/iu),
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

/**
 * On a 320px phone, inside the settings page's own padding, the placeholder stays inside its box.
 * The width is set on the page here rather than by the viewport, so the story measures the same
 * layout whatever the canvas size.
 */
export const PhoneLoading = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
		loading: true,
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

/** Failed load → the shared error alert, with a retry. */
export const ErrorState = meta.story({
	args: {
		workspaces: [],
		isSlackLinked: true,
		canConnectSlack: true,
		isError: true,
		error: { detail: "Slack is not responding." },
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(/could not load your slack preferences/iu);
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(args.onRetry).toHaveBeenCalled();
	},
});
