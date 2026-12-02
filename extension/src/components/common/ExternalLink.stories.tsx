import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ExternalLink } from "~/components/common/ExternalLink";

const meta = preview.meta({
	component: ExternalLink,
	tags: ["autodocs"],
	args: {
		href: "https://hephaestus.example.test/w/team/feedback/4009",
		allowedOrigin: "https://hephaestus.example.test",
		children: "Open in Hephaestus",
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: /Open in Hephaestus/u });
		await expect(link).toHaveAttribute("target", "_blank");
		await expect(link).toHaveAttribute("rel", "noreferrer noopener");
	},
});

export const OtherOrigin = meta.story({
	args: { href: "https://evil.example/phish" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.getByText("Open in Hephaestus")).toBeVisible();
	},
});

export const ScriptUrl = meta.story({
	// oxlint-disable-next-line no-script-url -- The story proves such an address never becomes a link.
	args: { href: "javascript:alert(1)" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
