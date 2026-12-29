import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink, OutboundMark } from "./inline-link";

const meta = preview.meta({
	component: InlineLink,
	subcomponents: { OutboundMark },
	parameters: { controls: { include: ["children", "tone"] }, layout: "centered" },
	argTypes: {
		children: { control: "text" },
		tone: {
			control: "select",
			options: ["default", "prose", "action", "muted", "count", "inherit"],
		},
	},
	args: { children: "the proposed changes", tone: "default" },
	render: (args) => (
		<p className="max-w-md text-sm">
			Review <InlineLink {...args} />.
		</p>
	),
});

/** A name that opens something on this page is a button in the running text. */
export const OpensALevel = meta.story({
	args: { onClick: fn() },
	play: async ({ args, canvas, userEvent }) => {
		const link = canvas.getByRole("button", { name: "the proposed changes" });
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledOnce();
	},
});

/** An address on this site: a plain link, nothing added. */
export const Internal = meta.story({
	args: { href: "/w/hephaestus/practices", children: "your practice profile" },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "your practice profile" });
		await expect(link).not.toHaveAttribute("target");
	},
});

/**
 * The provider's page opens in a new tab, and the link says so to a screen reader as well as with
 * the icon.
 */
export const External = meta.story({
	args: {
		href: "https://github.com/hephaestus-build/Hephaestus/pull/22",
		external: true,
		children: "#22",
	},
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "#22 (opens in a new tab)" });
		await expect(link).toHaveAttribute("target", "_blank");
		await expect(link).toHaveAttribute("rel", "noopener noreferrer");
	},
});

/** Missing and empty addresses both leave plain text. */
export const NoAddress = meta.story({
	args: { children: "!425" },
	render: (args) => (
		<p className="max-w-md text-sm">
			Neither <InlineLink {...args} /> nor{" "}
			<InlineLink {...args} href="" external>
				#318
			</InlineLink>{" "}
			carries an address.
		</p>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByText("(opens in a new tab)")).toBeNull();
		for (const label of ["!425", "#318"]) {
			const word = canvas.getByText(label);
			await expect(word.tagName).toBe("SPAN");
			await expect(word).not.toHaveAttribute("target");
		}
	},
});

/**
 * A figure that opens the rows it counts carries a faint underline at rest, so a row of figures
 * shows which ones open; a figure with no list to open stays a plain word.
 */
export const Count = meta.story({
	args: { tone: "count", href: "/w/demo/admin/practices/reviews", children: "2 failed" },
	render: (args) => (
		<p className="max-w-md text-sm text-muted-foreground">
			<InlineLink {...args} /> ·{" "}
			<InlineLink tone="count" href="">
				1 canceled
			</InlineLink>
		</p>
	),
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "2 failed" });
		await expect(getComputedStyle(link).textDecorationLine).toBe("underline");
		await expect(getComputedStyle(canvas.getByText("1 canceled")).textDecorationLine).toBe("none");
	},
});

/** A router can supply the element and keep control of navigation. */
export const CustomLink = meta.story({
	args: { render: <a href="/settings" />, children: "your settings" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "your settings" })).toHaveAttribute(
			"href",
			"/settings",
		);
	},
});

export const DarkMode = meta.story({
	...External.input,
	globals: { theme: "dark" },
});

/** A caller can cancel navigation. The visible new-tab cue must agree with the anchor. */
export const NavigationEvents = meta.story({
	args: {
		children: "Review",
		external: true,
		href: "#review",
		target: "_self",
		rel: "author",
		onClick: fn((event: React.MouseEvent<HTMLElement>) => event.preventDefault()),
	},
	play: async ({ args, canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "Review (opens in a new tab)" });
		await userEvent.click(link);
		await expect(args.onClick).toHaveBeenCalledOnce();
		await expect(link).toHaveAttribute("target", "_blank");
		await expect(link).toHaveAttribute("rel", "noopener noreferrer");
	},
});

export const InContext = meta.story({
	args: { tone: "prose", children: "your settings" },
	render: ({ tone, children }) => (
		<div className="grid max-w-64 gap-3 text-sm">
			<p>
				Open{" "}
				<InlineLink tone={tone} href="/settings">
					{children}
				</InlineLink>{" "}
				to connect a new account.
			</p>
			<div className="flex items-center gap-2">
				<InlineLink tone="action" href="/reviews">
					Check the build
				</InlineLink>
				<InlineLink tone="muted" href="/reviews/42">
					#42
				</InlineLink>
			</div>
			<p className="text-muted-foreground">
				<InlineLink tone="inherit">No review yet</InlineLink>
			</p>
		</div>
	),
});

export const InAList = meta.story({
	args: {
		external: true,
		href: "https://example.org/notes",
		revealArrowOnIntent: true,
		children: "the field notes",
	},
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "the field notes (opens in a new tab)" });
		const arrow = link.querySelector("svg");
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expect(arrow).toHaveStyle({ opacity: "1" });
	},
});
