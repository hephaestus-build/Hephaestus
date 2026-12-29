import { fireEvent, render, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { WorkspaceSlackPreferences } from "@/api/types.gen";

import {
	SlackPreferencesSection,
	type SlackPreferencesSectionProps,
} from "./SlackPreferencesSection";

const workspace: WorkspaceSlackPreferences = {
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

describe("SlackPreferencesSection", () => {
	// The irreversible-deletion guard is safety-critical, so it is asserted here in the fast jsdom
	// lane in addition to the `ConfirmTurningOff` Storybook story (browser lane). Flipping the switch
	// OFF must NOT fire the mutation on its own — only confirming the dialog may, and only with
	// (workspaceSlug, false). A regression that dropped the confirm gate, or passed the wrong args,
	// would fail these assertions.
	it("confirms before turning message use OFF — the switch alone would silently delete collected data", () => {
		const onToggleChannelMessages =
			vi.fn<SlackPreferencesSectionProps["onToggleChannelMessages"]>();
		render(
			<SlackPreferencesSection
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[workspace]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onRevokePersonalContext={vi.fn()}
			/>,
		);

		const row = screen.getByRole("group", { name: "Hephaestus Test Slack preferences" });
		within(row).getByText(/2 active monitored channels/u);

		fireEvent.click(within(row).getByRole("switch", { name: /use your channel messages/iu }));

		// The flip alone must NOT delete anything — an irreversible deletion is gated by a confirmation.
		expect(onToggleChannelMessages).not.toHaveBeenCalled();

		fireEvent.click(screen.getByRole("button", { name: "Stop using and delete" }));

		expect(onToggleChannelMessages).toHaveBeenCalledWith("hephaestustest", false);
	});

	it("canceling the confirmation leaves message use ON", () => {
		const onToggleChannelMessages =
			vi.fn<SlackPreferencesSectionProps["onToggleChannelMessages"]>();
		render(
			<SlackPreferencesSection
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[workspace]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onRevokePersonalContext={vi.fn()}
			/>,
		);

		fireEvent.click(screen.getByRole("switch", { name: /use your channel messages/iu }));
		fireEvent.click(screen.getByRole("button", { name: "Cancel" }));

		expect(onToggleChannelMessages).not.toHaveBeenCalled();
		screen.getByRole("switch", { name: /use your channel messages/iu });
	});

	it("lets a person turn message use off, but not on, after the Slack app was removed", () => {
		const onToggleChannelMessages =
			vi.fn<SlackPreferencesSectionProps["onToggleChannelMessages"]>();
		const section = (channelMessagesAllowed: boolean) => (
			<SlackPreferencesSection
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[
					{
						...workspace,
						removed: true,
						bindingRevision: undefined,
						channelMessagesAllowed,
					},
				]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onRevokePersonalContext={vi.fn()}
			/>
		);
		const { rerender } = render(section(true));

		screen.getByText("Slack removed");
		expect(screen.queryByText("Check your Slack connection")).toBeNull();
		fireEvent.click(screen.getByRole("switch", { name: /use your channel messages/iu }));
		fireEvent.click(screen.getByRole("button", { name: "Stop using and delete" }));
		expect(onToggleChannelMessages).toHaveBeenCalledExactlyOnceWith("hephaestustest", false);

		rerender(section(false));
		fireEvent.click(screen.getByRole("switch", { name: /use your channel messages/iu }));
		screen.getByText(/Ask a workspace admin to reconnect Slack/u);
		expect(onToggleChannelMessages).toHaveBeenCalledOnce();
	});

	it("offers the personal context only to a person who allowed it, to turn it off", () => {
		const onRevokePersonalContext = vi.fn();
		const section = (granted: boolean, connection?: Partial<WorkspaceSlackPreferences>) => (
			<SlackPreferencesSection
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[
					{ ...workspace, ...connection, personalContext: { granted, termsVersion: 1 } },
				]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={vi.fn()}
				onRevokePersonalContext={onRevokePersonalContext}
			/>
		);
		const { rerender } = render(section(false));
		expect(screen.queryByRole("switch", { name: /personal context/iu })).toBeNull();

		rerender(section(true));
		fireEvent.click(screen.getByRole("switch", { name: /personal context/iu }));
		expect(onRevokePersonalContext).toHaveBeenCalledExactlyOnceWith("hephaestustest");

		// Also after a disconnect.
		rerender(section(true, { slackAccountConnected: false, bindingRevision: undefined }));
		fireEvent.click(screen.getByRole("switch", { name: /personal context/iu }));
		expect(onRevokePersonalContext).toHaveBeenCalledTimes(2);
	});

	it("does not fake controls when Slack is linked but no workspace is available", () => {
		render(
			<SlackPreferencesSection
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={vi.fn<SlackPreferencesSectionProps["onToggleChannelMessages"]>()}
				onRevokePersonalContext={vi.fn()}
			/>,
		);

		screen.getByText(/Slack is connected/iu);
		expect(screen.queryByRole("switch")).toBeNull();
	});
});
