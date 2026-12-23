import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { StyleWithCustomProperties } from "./custom-properties";
import { Hephaestus, HephaestusHolds } from "./Hephaestus";
import { LandingCard } from "./LandingCards";

const FIGURE = { "--figure": "10rem" } satisfies StyleWithCustomProperties;

const meta = preview.meta({
	component: Hephaestus,
	tags: ["autodocs"],
	decorators: [
		(Story) => (
			<div className="flex flex-wrap gap-10 p-6" style={FIGURE}>
				<Story />
			</div>
		),
	],
});

export const Calm = meta.story();

/** Every face it has. Each one belongs to a moment of the page. */
export const Moods = meta.story({
	render: () => (
		<>
			<Hephaestus mood="calm" />
			<Hephaestus mood="glad" />
			<Hephaestus mood="curious" />
			<Hephaestus mood="thinking" lit />
			<Hephaestus mood="quiet" />
		</>
	),
	play: async ({ canvas }) => {
		// A picture only: what Hephaestus says stands beside it as text.
		await expect(canvas.queryByRole("img")).toBeNull();
	},
});

export const Looks = meta.story({
	render: () => (
		<>
			<Hephaestus looks="left" />
			<Hephaestus looks="down" />
			<Hephaestus looks="right" />
		</>
	),
});

export const HoldsACard = meta.story({
	render: () => (
		<HephaestusHolds mood="glad" className="w-96">
			<LandingCard tilt={-1.5}>
				<p className="px-4 pt-12 pb-6 text-lg">Something worth keeping.</p>
			</LandingCard>
		</HephaestusHolds>
	),
});

export const DarkMode = Moods.extend({ globals: { theme: "dark" } });
