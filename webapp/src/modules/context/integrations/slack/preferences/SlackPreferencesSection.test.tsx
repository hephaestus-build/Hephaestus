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
	directMessagesAllowed: false,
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
				title="Slack messages"
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[workspace]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onToggleDirectMessages={vi.fn()}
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
				title="Slack messages"
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[workspace]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={onToggleChannelMessages}
				onToggleDirectMessages={vi.fn()}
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
				title="Slack messages"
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
				onToggleDirectMessages={vi.fn()}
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

	it("lets the owner withdraw permission even after a disconnect", () => {
		const onToggleDirectMessages = vi.fn();
		const section = (granted: boolean, connection?: Partial<WorkspaceSlackPreferences>) => (
			<SlackPreferencesSection
				title="Slack messages"
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[{ ...workspace, ...connection, directMessagesAllowed: granted }]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={vi.fn()}
				onToggleDirectMessages={onToggleDirectMessages}
			/>
		);
		const { rerender } = render(section(false));
		expect(
			screen.getByRole("switch", { name: /message me first/iu }).getAttribute("aria-checked"),
		).toBe("false");

		rerender(section(true));
		fireEvent.click(screen.getByRole("switch", { name: /message me first/iu }));
		expect(onToggleDirectMessages).toHaveBeenCalledExactlyOnceWith(
			"hephaestustest",
			false,
			undefined,
		);

		// Also after a disconnect.
		rerender(section(true, { slackAccountConnected: false, bindingRevision: undefined }));
		fireEvent.click(screen.getByRole("switch", { name: /message me first/iu }));
		expect(onToggleDirectMessages).toHaveBeenCalledTimes(2);
	});

	it("does not fake controls when Slack is linked but no workspace is available", () => {
		render(
			<SlackPreferencesSection
				title="Slack messages"
				state={{ status: "ready", pending: false, onReload: vi.fn() }}
				workspaces={[]}
				isSlackLinked
				canConnectSlack
				onConnectSlack={vi.fn()}
				onToggleChannelMessages={vi.fn<SlackPreferencesSectionProps["onToggleChannelMessages"]>()}
				onToggleDirectMessages={vi.fn()}
			/>,
		);

		screen.getByText(/Slack is connected/iu);
		expect(screen.queryByRole("switch")).toBeNull();
	});
});
