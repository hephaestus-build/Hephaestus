import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { StyleWithCustomProperties } from "./custom-properties";
import { Hephaestus } from "./Hephaestus";
import { LandingBubble } from "./LandingCards";
import styles from "./LandingHero.module.css";

const meta = preview.meta({
	component: Hephaestus,
	parameters: { layout: "fullscreen" },
});

/**
 * The picture of a shared link (`webapp/scripts/export-assets.ts`). It fills the window, so the
 * exporter's window size is the size of the picture.
 */
export const Default = meta.story({
	render: () => (
		<div
			data-export="share-card"
			className="isolate grid h-dvh grid-cols-[minmax(0,1fr)_auto] items-center gap-12 overflow-hidden bg-background pr-24 pl-20 text-foreground"
			style={{ "--figure": "19rem" } satisfies StyleWithCustomProperties}
		>
			<div>
				<p className={styles.headline}>
					Your personal <span className={styles.underlined}>AI mentor.</span>
				</p>
				<p className="mt-12 text-3xl font-semibold tracking-tight">
					Let’s start with what you do well.
				</p>
			</div>
			<div className="flex flex-col items-center gap-8">
				<LandingBubble tail="down" speaker="Hephaestus says:">
					<p className="text-2xl leading-snug font-bold tracking-tight">Hi, I’m Hephaestus.</p>
					<p className="mt-0.5 text-lg leading-snug">What are you learning these days?</p>
				</LandingBubble>
				<Hephaestus mood="glad" />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hi, I’m Hephaestus.")).toBeVisible();
	},
});
