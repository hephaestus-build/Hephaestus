import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";

import { DISCONNECT_EFFECTS } from "./disconnect-fixtures";
import { OutlineConnectCard } from "./outline/OutlineConnectCard";
import { WorkspaceRepositoryDisconnect } from "./WorkspaceRepositoryDisconnect";
import { WorkspaceSlackConnectionSettings } from "./WorkspaceSlackConnectionSettings";

afterEach(cleanup);

type OnDisconnect = (target: DisconnectTarget) => void;

const pages: {
	name: string;
	sharesWork: boolean;
	page: (target: DisconnectTarget, on: OnDisconnect) => ReactNode;
}[] = [
	{
		name: "GitLab",
		sharesWork: true,
		page: (target, onDisconnect) => (
			<WorkspaceRepositoryDisconnect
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
		sharesWork: true,
		page: (target, onDisconnect) => (
			<WorkspaceRepositoryDisconnect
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
		sharesWork: false,
		page: (target, onDisconnect) => (
			<WorkspaceSlackConnectionSettings
				state="connected"
				scopeCheck={{
					status: "ready",
					accepted: true,
					missingScopes: [],
					onRetry: vi.fn(),
					pending: false,
				}}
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
		sharesWork: false,
		page: (target, onDisconnect) => (
			<OutlineConnectCard
				connection={{ reference: target.reference, state: "ACTIVE", displayName: "Outline" }}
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
	async ({ name, page, sharesWork }) => {
		const user = userEvent.setup();
		const onDisconnect = vi.fn<OnDisconnect>();
		const reference = exampleReference({
			provider: name.toUpperCase(),
			kind: "tool",
			title: name,
			id: "7",
			host: "old.example.org",
		});
		const read = { connectionId: 7, reference, etag: '"1"' };
		const { rerender } = render(page(read, onDisconnect));
		await user.click(screen.getByRole("button", { name: `Disconnect ${name}…` }));
		const dialog = await screen.findByRole("alertdialog");

		// Another admin disconnected and connected it again, and the page reads the new state.
		rerender(
			page(
				{
					connectionId: 7,
					reference: exampleReference({
						provider: name.toUpperCase(),
						kind: "tool",
						title: name,
						id: "7",
						host: "new.example.org",
					}),
					etag: '"3"',
				},
				onDisconnect,
			),
		);
		expect(dialog.textContent.includes("Activity from this connection")).toBe(sharesWork);
		expect(dialog.textContent.includes("work that another connection or workspace also uses")).toBe(
			sharesWork,
		);
		expect(dialog.textContent).toContain("old.example.org");
		expect(dialog.textContent).not.toContain("new.example.org");
		await user.click(within(dialog).getByRole("button", { name: `Disconnect ${name}` }));

		expect(onDisconnect.mock.calls).toStrictEqual([[read]]);
	},
);
