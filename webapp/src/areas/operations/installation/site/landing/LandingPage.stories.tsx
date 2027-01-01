import type { ComponentProps } from "react";
import { expect, fn, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { PublicFooter } from "@/components/patterns/navigation/shell/PublicFooter";
import { PublicHeader } from "@/components/patterns/navigation/shell/PublicHeader";
import { SkipToContent } from "@/components/patterns/navigation/SkipToContent";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingPage } from "./LandingPage";

const directSignIn = fn();

function LandingStory({
	showPasskey,
	...args
}: ComponentProps<typeof LandingPage> & { showPasskey: boolean }) {
	return (
		<>
			<SkipToContent />
			<PublicHeader
				session="signed-out"
				sessionRetryPending={false}
				onSignIn={args.onSignIn}
				passkey={showPasskey ? { pending: false, onSignIn: directSignIn } : undefined}
				onRetrySession={fn()}
			/>
			<main id="main-content" tabIndex={-1}>
				<LandingPage {...args} />
			</main>
			<PublicFooter />
		</>
	);
}

const meta = preview.meta({
	component: LandingPage,
	tags: ["page"],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	args: { onSignIn: fn() },
	render: (args) => <LandingStory {...args} showPasskey />,
});

export const Default = meta.story();

export const WithoutPasskey = meta.story({
	render: (args) => <LandingStory {...args} showPasskey={false} />,
});

export const DirectSignIn = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Sign in with a passkey" }));
		await expect(directSignIn).toHaveBeenCalledOnce();
		await expect(args.onSignIn).not.toHaveBeenCalled();
	},
});

export const Phone = meta.story({
	parameters: { chromatic: { viewports: [375] } },
	globals: { viewport: { value: "mobile" } },
	play: async ({ args, canvas }) => {
		const header = within(canvas.getByRole("banner"));
		const signIn = header.getByRole("button", { name: "Sign in" });
		const hero = within(canvas.getByRole("region", { name: "Your personal AI mentor." }));
		await expect(hero.getAllByText("Example conversation")).toHaveLength(1);
		for (const element of [
			canvas.getByRole("heading", { level: 1 }),
			canvas.getByRole("link", { name: /^What can I ask/u }),
			canvas.getByRole("link", { name: /^Run it yourself/u }),
			signIn,
			canvas.getByText(/I say yes too quickly/u),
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
		const closing = within(
			canvas.getByRole("region", { name: "Start with the work in front of you." }),
		);
		const footer = within(canvas.getByRole("contentinfo"));
		const links = [
			canvas.getByRole("link", { name: "Skip to main content" }),
			header.getByRole("link", { name: "Hephaestus home" }),
			header.getByRole("button", { name: "Sign in with a passkey" }),
			header.getByRole("button", { name: "Sign in" }),
			canvas.getByRole("link", { name: /^What can I ask/u }),
			canvas.getByRole("link", { name: /^Run it yourself/u }),
		];
		for (const link of links) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
		}
		closing.getByRole("button", { name: "Sign in" }).focus();
		for (const link of [
			closing.getByRole("link", { name: /^Code on GitHub/u }),
			closing.getByRole("link", { name: "Developed at the Technical University of Munich" }),
			footer.getByRole("link", { name: "About" }),
		]) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
		}
	},
});
