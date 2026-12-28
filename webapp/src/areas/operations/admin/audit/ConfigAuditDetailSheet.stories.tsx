import { expect, fn, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { ConfigAuditEntryView } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";

import { ConfigAuditDetailSheet } from "./ConfigAuditDetailSheet";

const baseEntry: ConfigAuditEntryView = {
	id: 91,
	elevatedViaInstanceAdmin: false,
	occurredAt: new Date("2026-07-24T09:14:32Z"),
	action: "UPDATED",
	entityType: "MODEL_ASSIGNMENT",
	entityId: "PRACTICE_REVIEW",
	actorKind: "USER",
	actorAccountId: 7,
	actor: { id: 7, displayName: "Ada Lovelace", email: "ada@example.com" },
	workspaceId: 3,
	changedKeys: ["timeoutSeconds", "enabled"],
	oldValue: JSON.stringify({ timeoutSeconds: 600, enabled: false }),
	newValue: JSON.stringify({ timeoutSeconds: 900, enabled: true }),
};

const meta = preview.meta({
	component: ConfigAuditDetailSheet,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	args: {
		entry: baseEntry,
		open: true,
		onOpenChange: fn(),
		resolveWorkspaceName: (id: number) => (id === 3 ? "Acme" : undefined),
	},
});

export const Default = meta.story({
	play: async () => {
		const body = within(document.body);
		await expectSettledVisible(await body.findByText("Acme (#3)"));
		await expectSettledVisible(await body.findByText("Time limit (seconds)"));
	},
});

export const SystemActor = meta.story({
	args: {
		entry: { ...baseEntry, actorKind: "SYSTEM", actor: undefined, actorAccountId: undefined },
	},
});

export const Impersonated = meta.story({
	args: {
		entry: {
			...baseEntry,
			actorKind: "IMPERSONATED",
			actingAccountId: 1,
			actingActor: { id: 1, displayName: "Grace Hopper", email: "grace@example.com" },
		},
	},
});

export const Created = meta.story({
	args: {
		entry: {
			...baseEntry,
			action: "CREATED",
			oldValue: undefined,
			changedKeys: undefined,
			newValue: JSON.stringify({ timeoutSeconds: 600, enabled: false }),
		},
	},
});

export const Deleted = meta.story({
	args: {
		entry: { ...baseEntry, action: "DELETED", newValue: undefined, changedKeys: undefined },
	},
});

export const ElevatedAccess = meta.story({
	args: { entry: { ...baseEntry, elevatedViaInstanceAdmin: true } },
	play: async () => {
		const body = within(document.body);
		await expectSettledVisible(await body.findByText("Access"));
		await expectSettledVisible(await body.findByText(/Access through the instance admin role/iu));
	},
});

export const NoWorkspace = meta.story({
	args: { entry: { ...baseEntry, workspaceId: undefined } },
});

export const RawSnapshotsRevealed = meta.story({
	play: async () => {
		const body = within(document.body);
		const trigger = await body.findByRole("button", { name: "Show raw snapshots" });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		// Each snapshot is titled with its side of the change and copies as stored.
		await expectSettledVisible(await body.findByRole("button", { name: "Copy before snapshot" }));
		await expect(body.getByRole("button", { name: "Copy before snapshot" })).toBeEnabled();
		await expect(body.getByRole("button", { name: "Copy after snapshot" })).toBeEnabled();
		await expect(
			body.getByRole("button", { name: "Copy after snapshot" }).closest("[data-slot=code-block]"),
		).toHaveTextContent('"timeoutSeconds": 900');
	},
});

export const Closed = meta.story({
	args: { open: false },
});

export const ShareableWorkspaceEntry = meta.story({
	args: { shareAddress: (id) => `https://hephaestus.example/w/acme/settings/audit?entry=${id}` },
	play: async () => {
		await expectSettledVisible(
			await within(document.body).findByRole("button", { name: "Copy audit entry link" }),
		);
	},
});
