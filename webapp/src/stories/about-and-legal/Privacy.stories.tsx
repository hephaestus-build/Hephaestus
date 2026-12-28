import { expect, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { NOT_PUBLISHED } from "./legal-texts";
import { ShellWithPages } from "./shell-with-pages";

const meta = preview.meta({
	component: ShellWithPages,
	parameters: { layout: "fullscreen", router: { initialUrl: "/privacy" } },
	args: { reader: "member" },
	tags: ["page"],
});

const SECTION = "3. Why we process it, and on which legal basis";

export const SignedIn = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Privacy");
		const link = canvas.getByRole("link", { name: SECTION });
		const section = canvas.getByRole("region", { name: SECTION });
		await expect(link).toHaveAttribute("href", `#${section.id}`);
		section.scrollIntoView();
		await waitFor(async () => expect(link).toHaveAttribute("aria-current", "location"));
	},
});

/** Without room beside the text, one bar names the present section and opens the contents. */
export const ContentsInABar = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas, userEvent }) => {
		const bar = within(canvas.getByRole("navigation", { name: "Contents" })).getByRole("button");
		await userEvent.click(bar);
		const section = canvas.getByRole("region", { name: SECTION });
		await expect(await screen.findByRole("menuitem", { name: SECTION })).toHaveAttribute(
			"href",
			`#${section.id}`,
		);
		await userEvent.keyboard("{Escape}");
		section.scrollIntoView();
		await waitFor(async () => expect(bar).toHaveTextContent(SECTION));
	},
});

export const SignedInDark = meta.story({ globals: { theme: "dark" } });

export const SignedInPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

export const SignedOut = meta.story({ args: { reader: "signed-out" } });

export const SignedOutPhone = meta.story({
	args: { reader: "signed-out" },
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

/** What anybody reads where the operator published nothing. */
export const NotPublishedVisitor = meta.story({
	args: { reader: "signed-out", privacy: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});

/** Only an instance admin can do something about it, so only they read where. */
export const NotPublishedAdmin = meta.story({
	args: { reader: "instance-admin", privacy: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Publish the legal pages/u })).toBeVisible();
	},
});
