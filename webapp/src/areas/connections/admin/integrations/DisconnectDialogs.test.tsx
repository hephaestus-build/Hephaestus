import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";

import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";

import { DISCONNECT_EFFECTS } from "./disconnect-fixtures";
import { OutlineConnectCard } from "./outline/OutlineConnectCard";
import { WorkspaceScmDisconnect } from "./WorkspaceScmDisconnect";
import { WorkspaceSlackConnectionSettings } from "./WorkspaceSlackConnectionSettings";

afterEach(cleanup);

type OnDisconnect = (target: DisconnectTarget) => void;

const pages: { name: string; page: (target: DisconnectTarget, on: OnDisconnect) => ReactNode }[] = [
	{
		name: "GitLab",
		page: (target, onDisconnect) => (
			<WorkspaceScmDisconnect
				tool="GITLAB"
				target={target}
				disconnectEffects={DISCONNECT_EFFECTS.GITLAB}
				onDisconnect={onDisconnect}
				pending={false}
			/>
		),
	},
	{
		name: "GitHub",
		page: (target, onDisconnect) => (
			<WorkspaceScmDisconnect
				tool="GITHUB_APP"
				target={target}
				disconnectEffects={DISCONNECT_EFFECTS.GITHUB_APP}
				onDisconnect={onDisconnect}
				pending={false}
			/>
		),
	},
	{
		name: "Slack",
		page: (target, onDisconnect) => (
			<WorkspaceSlackConnectionSettings
				state="connected"
				scopeCheck={{ status: "ready", missingScopes: [] }}
				onReconnect={vi.fn()}
				reconnectPending={false}
				disconnectTarget={target}
				disconnectEffects={DISCONNECT_EFFECTS.SLACK}
				onDisconnect={onDisconnect}
				disconnectPending={false}
			/>
		),
	},
	{
		name: "Outline",
		page: (target, onDisconnect) => (
			<OutlineConnectCard
				connected
				connectionState="ACTIVE"
				onConnect={vi.fn()}
				onReplaceToken={async () => true}
				disconnectTarget={target}
				disconnectEffects={DISCONNECT_EFFECTS.OUTLINE}
				onDisconnect={onDisconnect}
			/>
		),
	},
];

it.each(pages)(
	"confirms the $name connection that the dialog opened with, also after a refresh",
	async ({ name, page }) => {
		const user = userEvent.setup();
		const onDisconnect = vi.fn<OnDisconnect>();
		const read = { connectionId: 7, etag: '"1"' };
		const { rerender } = render(page(read, onDisconnect));
		await user.click(screen.getByRole("button", { name: `Disconnect ${name}…` }));
		const dialog = await screen.findByRole("alertdialog");

		// Another admin disconnected and connected it again, and the page reads the new state.
		rerender(page({ connectionId: 7, etag: '"3"' }, onDisconnect));
		await user.click(within(dialog).getByRole("button", { name: `Disconnect ${name}` }));

		expect(onDisconnect.mock.calls).toStrictEqual([[read]]);
	},
);
