import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Alert, AlertTitle } from "@/components/ui/alert";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "./PageHeader";
import { PageLayout } from "./PageLayout";
import { Section } from "./Section";
import { PageNotice, StandardPageSurface } from "./StandardPageSurface";

/** The route owns the margins. Choose a width to suit the task and keep it through loading and retry. */
const meta = preview.meta({
	component: PageLayout,
	subcomponents: { StandardPageSurface, PageNotice },
	parameters: { layout: "fullscreen" },

	args: {
		width: "standard",
		children: (
			<>
				<PageHeader
					back={<PageBackLink render={<a href="/settings" />}>Back to settings</PageBackLink>}
					title="Active sessions"
					description="Check where you’re signed in."
				/>
				<Section title="This device">
					<p className="text-sm">Safari on macOS</p>
				</Section>
				<Section title="Other devices">
					<p className="text-sm text-muted-foreground">You’re signed in only on this device.</p>
				</Section>
			</>
		),
	},
});

export const Standard = meta.story({ decorators: [withStandardPage] });

/** The header, section and return link share the route inset even at 320 CSS pixels. */
export const Phone = meta.story({
	decorators: [withStandardPage],
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const title = canvas.getByRole("heading", { level: 1 }).getBoundingClientRect();
		const section = canvas.getByRole("region", { name: "This device" }).getBoundingClientRect();
		await expect(title.left).toBe(16);
		await expect(section.left).toBe(title.left);
		await expect(section.right).toBe(document.documentElement.clientWidth - 16);
		await expect(canvas.getByRole("link", { name: "Back to settings" })).toHaveAttribute(
			"href",
			"/settings",
		);
	},
});

/** A server notice belongs to the shell. A narrower task stays centered below it. */
export const Focused = meta.story({
	args: { width: "focused" },
	decorators: [
		(Story) => (
			<>
				<PageNotice>
					<Alert>
						<AlertTitle>Hephaestus is in silent mode.</AlertTitle>
					</Alert>
				</PageNotice>
				<StandardPageSurface>
					<Story />
				</StandardPageSurface>
			</>
		),
	],
	globals: { theme: "dark" },
});
