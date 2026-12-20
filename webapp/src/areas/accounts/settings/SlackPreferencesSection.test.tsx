import { fireEvent, render, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { SlackUserWorkspacePreferences } from "@/api/types.gen";

import {
	SlackPreferencesSection,
	type SlackPreferencesSectionProps,
} from "./SlackPreferencesSection";

const workspace: SlackUserWorkspacePreferences = {
	workspaceSlug: "hephaestustest",
	workspaceName: "Hephaestus Test",
	slackTeamId: "T1",
	slackTeamName: "hephaestus-test",
	channelMessagesAllowed: true,
	activeMonitoredChannelCount: 2,
	personalContext: { granted: false, termsVersion: 1 },
	paused: false,
	slackAccountConnected: true,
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
				pending={false}
				workspaces={[workspace]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onGrantPersonalContext={vi.fn()}
				onRevokePersonalContext={vi.fn()}
			/>,
		);

		const row = screen.getByRole("group", { name: "Hephaestus Test Slack preferences" });
		within(row).getByText("2 active monitored channels");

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
				pending={false}
				workspaces={[workspace]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onGrantPersonalContext={vi.fn()}
				onRevokePersonalContext={vi.fn()}
			/>,
		);

		fireEvent.click(screen.getByRole("switch", { name: /use your channel messages/iu }));
		fireEvent.click(screen.getByRole("button", { name: "Cancel" }));

		expect(onToggleChannelMessages).not.toHaveBeenCalled();
		screen.getByRole("switch", { name: /use your channel messages/iu });
	});

	it("does not fake controls when Slack is linked but no workspace is available", () => {
		render(
			<SlackPreferencesSection
				pending={false}
				workspaces={[]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={vi.fn<SlackPreferencesSectionProps["onToggleChannelMessages"]>()}
				onGrantPersonalContext={vi.fn()}
				onRevokePersonalContext={vi.fn()}
			/>,
		);

		screen.getByText(/Slack is connected/iu);
		expect(screen.queryByRole("switch")).toBeNull();
	});
});
