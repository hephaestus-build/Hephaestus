import type { ComponentProps } from "react";
import { expect, fn, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { PublicFooter } from "@/components/patterns/navigation/shell/PublicFooter";
import { PublicHeader } from "@/components/patterns/navigation/shell/PublicHeader";
import { SkipToContent } from "@/components/patterns/navigation/SkipToContent";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingPage } from "./LandingPage";

const signIn = fn();

const meta = preview.meta({
	component: LandingPage,
	tags: ["page"],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	args: { host: "hephaestus.example.org" },
	render: (args: ComponentProps<typeof LandingPage>) => (
		<>
			<SkipToContent />
			<PublicHeader
				session="signed-out"
				sessionRetryPending={false}
				onSignIn={signIn}
				onRetrySession={fn()}
			/>
			<main id="main-content" tabIndex={-1}>
				<LandingPage {...args} />
			</main>
			<PublicFooter />
		</>
	),
});

export const Default = meta.story();

/** The first screen of a phone says what Hephaestus is and leads to the example. */
export const Phone = meta.story({
	parameters: { chromatic: { viewports: [375] } },
	globals: { viewport: { value: "mobile" } },
	play: async ({ canvas }) => {
		const button = within(canvas.getByRole("banner")).getByRole("button", { name: "Sign in" });
		for (const element of [
			canvas.getByRole("heading", { level: 1 }),
			canvas.getByRole("link", { name: "See an example of feedback" }),
			button,
		]) {
			await expect(element.getBoundingClientRect().bottom).toBeLessThanOrEqual(667);
		}
		await userEvent.click(button);
		await expect(signIn).toHaveBeenCalledOnce();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	args: { host: "hephaestus.a-department-with-a-long-name.university.example.org:8443" },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const KeyboardPath = meta.story({
	play: async ({ canvas }) => {
		const header = within(canvas.getByRole("banner"));
		for (const control of [
			canvas.getByRole("link", { name: "Skip to main content" }),
			header.getByRole("link", { name: "Hephaestus home" }),
			header.getByRole("button", { name: "Sign in" }),
			canvas.getByRole("link", { name: "See an example of feedback" }),
			canvas.getByRole("link", { name: /^What can I ask/u }),
		]) {
			await userEvent.tab();
			await expect(control).toHaveFocus();
		}
	},
});
