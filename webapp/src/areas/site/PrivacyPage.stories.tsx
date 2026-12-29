import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { NOT_PUBLISHED, PUBLISHED_PRIVACY } from "@/stories/legal-texts";

import { PrivacyPage } from "./PrivacyPage";

const meta = preview.meta({
	component: PrivacyPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: { reader: "member", state: PUBLISHED_PRIVACY },
	tags: ["page"],
});

const SECTION = "3. Why we process it, and on which legal basis";

export const Default = meta.story({
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: SECTION });
		const section = canvas.getByRole("region", { name: SECTION });
		await expect(link).toHaveAttribute("href", `#${section.id}`);
		const box = () => {
			const { width, height } = link.querySelector("span")?.getBoundingClientRect() ?? {};
			const text = document.createRange();
			text.selectNodeContents(link);
			return [width, height, text.getBoundingClientRect().width];
		};
		const before = box();
		section.scrollIntoView();
		await waitFor(async () => expect(link).toHaveAttribute("aria-current", "location"));
		// The words of the present entry stay where they are.
		await expect(box()).toEqual(before);
		window.scrollTo(0, 0);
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
		// A link under the bar comes out from under it when the keyboard reaches it.
		const link = within(section.parentElement ?? section).getAllByRole("link")[0];
		window.scrollBy(0, (link?.getBoundingClientRect().top ?? 0) - 12);
		link?.focus();
		await waitFor(async () =>
			expect(link?.getBoundingClientRect().top).toBeGreaterThan(bar.getBoundingClientRect().bottom),
		);
	},
});

/** The settings of an account lead through the sign-in. */
export const SignedOut = meta.story({
	args: { reader: "signed-out" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Export account data" })).toHaveAttribute(
			"href",
			"/settings/account#export",
		);
	},
});

/** What anybody reads where the operator published nothing. */
export const NotPublishedVisitor = meta.story({
	args: { reader: "signed-out", state: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});

/** Only an instance admin can do something about it, so only they read where. */
export const NotPublishedAdmin = meta.story({
	args: { reader: "instance-admin", state: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Publish the legal pages/u })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Loading the privacy notice" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LoadFailed = meta.story({
	args: { state: { status: "error", onRetry: fn(), pending: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the privacy notice",
		);
	},
});
