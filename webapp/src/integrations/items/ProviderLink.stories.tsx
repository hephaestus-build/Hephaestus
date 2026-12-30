import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ProviderLink } from "./ProviderLink";

const meta = preview.meta({
	component: ProviderLink,
	args: {
		href: "https://code.example.org/map/routes/-/blob/f4286a2/src/routes.ts#L42",
		children: "src/routes.ts:42",
	},
});
export const FileLine = meta.story({
	play: async ({ canvas, args }) => {
		const link = canvas.getByRole("link", { name: /src\/routes.ts:42.*opens in a new tab/u });
		await expect(link).toHaveAttribute("href", args.href);
		await expect(link).toHaveAttribute("target", "_blank");
	},
});
export const MissingAddress = meta.story({
	args: { href: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.getByText("src/routes.ts:42")).toBeVisible();
	},
});
export const Explicit = meta.story({
	args: { explicit: true, children: "Open in GitLab", className: "text-xs" },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: /Open in GitLab/u });
		const arrow = link.querySelector("svg");
		if (!arrow) {
			throw new Error("Missing external link icon");
		}
		const center = (node: Element) => {
			const box = node.getBoundingClientRect();
			return box.y + box.height / 2;
		};
		await expect(Math.abs(center(link) - center(arrow))).toBeLessThanOrEqual(1);
	},
});
export const UnsupportedAddress = meta.story({
	args: { href: "file:///etc/hosts" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
