import preview from "#.storybook/preview";

import type { StyleWithCustomProperties } from "./custom-properties";
import { Hephaestus } from "./Hephaestus";
import { LandingSeat } from "./LandingSeat";

const meta = preview.meta({
	component: LandingSeat,
	tags: ["autodocs"],
	decorators: [
		(Story) => (
			<div
				className="p-6"
				style={{ "--seat": "12rem", "--figure": "8.5rem" } satisfies StyleWithCustomProperties}
			>
				<Story />
			</div>
		),
	],
});

export const Empty = meta.story();

export const WithHephaestus = meta.story({
	args: { taken: true, children: <Hephaestus mood="glad" stands={false} /> },
});
