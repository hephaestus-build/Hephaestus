import type { ComponentProps } from "react";
import { expect, fn, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import Footer from "@/components/layout/Footer";
import Header from "@/components/layout/Header";
import { SkipToContent } from "@/components/layout/SkipToContent";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingPage } from "./LandingPage";

const meta = preview.meta({
	component: LandingPage,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	args: { onSignIn: fn() },
	render: (args: ComponentProps<typeof LandingPage>) => (
		<>
			<SkipToContent />
			<Header
				publicLanding
				version="1.0.0"
				environmentName="Production"
				isProduction
				session="signed-out"
				sessionRetryPending={false}
				onLogin={args.onSignIn}
				onLogout={fn()}
				onRetrySession={fn()}
			/>
			<main id="main-content" tabIndex={-1}>
				<LandingPage {...args} />
			</main>
			<Footer isProduction />
		</>
	),
});

export const Default = meta.story();

export const Phone = meta.story({
	parameters: { chromatic: { viewports: [375] } },
	globals: { viewport: { value: "mobile" } },
	play: async ({ args, canvas }) => {
		const header = within(canvas.getByRole("banner"));
		const signIn = header.getByRole("button", { name: "Sign in" });
		await expect(header.queryByRole("link", { name: /Code on GitHub/u })).toBeNull();
		const hero = within(canvas.getByRole("region", { name: "Your personal AI mentor." }));
		for (const element of [
			canvas.getByRole("heading", { level: 1 }),
			canvas.getByRole("link", { name: "See an example of feedback" }),
			signIn,
			hero.getByText("Hi, I’m Hephaestus."),
			hero.getByRole("link", { name: /^Who can see what/u }),
		]) {
			await expect(element.getBoundingClientRect().bottom).toBeLessThanOrEqual(667);
		}
		await userEvent.click(signIn);
		await expect(args.onSignIn).toHaveBeenCalledOnce();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const KeyboardPath = meta.story({
	play: async ({ canvas }) => {
		const header = within(canvas.getByRole("banner"));
		const hero = within(canvas.getByRole("region", { name: "Your personal AI mentor." }));
		const closing = within(
			canvas.getByRole("region", { name: "Start with the work in front of you." }),
		);
		const footer = within(canvas.getByRole("contentinfo"));
		const links = [
			canvas.getByRole("link", { name: "Skip to main content" }),
			header.getByRole("link", { name: "Hephaestus home" }),
			header.getByRole("link", { name: /^Code on GitHub/u }),
			header.getByRole("button", { name: "Change theme" }),
			header.getByRole("button", { name: "Sign in" }),
			canvas.getByRole("link", { name: "See an example of feedback" }),
			hero.getByRole("button", { name: "Sign in" }),
			hero.getByRole("link", { name: /^Who can see what/u }),
		];
		for (const link of links) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
		}
		closing.getByRole("button", { name: "Sign in" }).focus();
		for (const link of [
			closing.getByRole("link", { name: /^Code on GitHub/u }),
			closing.getByRole("link", { name: "Developed at the Technical University of Munich" }),
			footer.getByRole("link", { name: /^AET Team/u }),
		]) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
		}
	},
});
