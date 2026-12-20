import preview from "#.storybook/preview";

import { expectNoOverflowingElement } from "@/stories/reflow";

import type { CatalogEntryStatus } from "./catalog-entry-state";
import { CatalogEntryBadges } from "./CatalogEntryBadges";

const status = (overrides: Partial<CatalogEntryStatus> = {}): CatalogEntryStatus => ({
	state: "FROM_HEPHAESTUS",
	changeKind: "NONE",
	excluded: false,
	...overrides,
});

const meta = preview.meta({
	component: CatalogEntryBadges,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { kind: "practice", status: status() },
});

export const Customized = meta.story({ args: { status: status({ state: "EDITED_HERE" }) } });

export const UpdateChangesReviewRules = meta.story({
	args: { status: status({ state: "UPDATE_WAITING", changeKind: "REVIEW" }) },
});

export const UpdateWordingOnly = meta.story({
	args: { status: status({ state: "UPDATE_WAITING", changeKind: "WORDING" }) },
});

export const NoHephaestusDefault = meta.story({ args: { status: status({ state: "YOURS" }) } });

export const RemovedFromDefaults = meta.story({
	args: { status: status({ state: "NO_LONGER_SHIPPED" }) },
});

export const Excluded = meta.story({
	args: { status: status({ excluded: true }), kind: "group" },
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
