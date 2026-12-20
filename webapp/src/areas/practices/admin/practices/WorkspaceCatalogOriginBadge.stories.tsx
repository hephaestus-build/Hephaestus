import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { ItemGroup } from "@/components/ui/item";
import { precedes } from "@/test/dom";

import { catalogOrigin, OWN_ORIGIN } from "./fixtures";
import { WorkspaceCatalogOriginBadge, CatalogOriginNote } from "./WorkspaceCatalogOriginBadge";

const meta = preview.meta({
	component: WorkspaceCatalogOriginBadge,
	tags: ["autodocs"],
	args: { kind: "practice", origin: catalogOrigin("clear-pr-description") },
});

export const MatchesCatalog = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Same as the catalog")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const WrittenHere = meta.story({
	args: { origin: OWN_ORIGIN },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/catalog|Edited here/u)).not.toBeInTheDocument();
	},
});

// The label carries the outcome, not just the event: nothing applies a catalog update to a
// workspace copy, so "the catalog changed" on its own invites the opposite reading.
export const UpdateWaiting = meta.story({
	args: { origin: catalogOrigin("clear-pr-description", "UPDATE_WAITING") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Catalog update waiting")).toBeVisible();
	},
});

export const EditedHere = meta.story({
	args: { origin: catalogOrigin("clear-pr-description", "EDITED_HERE", ["CRITERIA"]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Edited here")).toBeVisible();
		await expect(canvas.queryByText(/declined/iu)).not.toBeInTheDocument();
	},
});

export const NoLongerShipped = meta.story({
	args: { origin: catalogOrigin("clear-pr-description", "NO_LONGER_SHIPPED") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No longer in the catalog")).toBeVisible();
	},
});

export const GroupUpdateWaiting = meta.story({
	args: { kind: "group", origin: catalogOrigin("communication", "UPDATE_WAITING") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Catalog update waiting")).toBeVisible();
	},
});

const RESET_ACTION = (
	<Button size="sm" variant="outline" className="mt-2 self-start">
		Reset to catalog
	</Button>
);

/** The note holds the caller's action after the words it acts on, so both read as one item. */
export const Explained = meta.story({
	args: { origin: catalogOrigin("clear-pr-description", "EDITED_HERE", ["CRITERIA"]) },
	render: (args) => (
		<ItemGroup>
			<CatalogOriginNote {...args} action={RESET_ACTION} />
		</ItemGroup>
	),
	play: async ({ canvas }) => {
		const note = canvas.getByRole("listitem");
		await expect(within(note).getByText("Edited here")).toBeVisible();
		const explanation = within(note).getByText(/brings back the catalog’s version/u);
		const action = within(note).getByRole("button", { name: "Reset to catalog" });
		await expect(precedes(explanation, action)).toBe(true);
	},
});

/** A practice the workspace wrote has no catalog origin to explain, so the note and its action stay away. */
export const WrittenHereExplained = meta.story({
	args: { origin: OWN_ORIGIN },
	render: (args) => (
		<ItemGroup>
			<CatalogOriginNote {...args} action={RESET_ACTION} />
		</ItemGroup>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("listitem")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Reset to catalog" })).toBeNull();
	},
});

// The note names the page where the update is decided, with the title that page carries.
export const UpdateWaitingExplained = meta.story({
	args: { origin: catalogOrigin("clear-pr-description", "UPDATE_WAITING") },
	render: (args) => (
		<ItemGroup>
			<CatalogOriginNote {...args} />
		</ItemGroup>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Catalog update waiting")).toBeVisible();
		await expect(canvas.getByText(/until you decide in Catalog updates\./u)).toBeVisible();
	},
});
