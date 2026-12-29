import { useId } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import {
	SectionIndex,
	SectionIndexBody,
	SectionIndexCurrent,
	SectionIndexLink,
} from "./section-index";

const meta = preview.meta({
	component: SectionIndex,
	subcomponents: { SectionIndexLink, SectionIndexBody, SectionIndexCurrent },
	parameters: { layout: "fullscreen" },
});

function Guide() {
	const id = useId();
	const sections = [
		{
			id: `${id}-accounts`,
			title: "Accounts",
			text: "Connect a second sign-in method before you disconnect the first.",
		},
		{ id: `${id}-sessions`, title: "Sessions", text: "Sign out of a device you no longer use." },
	];
	return (
		<SectionIndex className="p-4">
			<nav aria-label="On this page" className="sticky top-0 flex gap-4 bg-background py-3">
				{sections.map((section) => (
					<SectionIndexLink
						key={section.id}
						targetId={section.id}
						className="text-sm underline-offset-4 hover:underline aria-[current=location]:font-semibold aria-[current=location]:text-highlight"
					>
						{section.title}
					</SectionIndexLink>
				))}
			</nav>
			<SectionIndexBody>
				{sections.map((section) => (
					<section
						key={section.id}
						tabIndex={-1}
						id={section.id}
						className="min-h-[65vh] scroll-mt-14 space-y-2 py-4"
					>
						<h2 className="text-lg font-semibold">{section.title}</h2>
						<p className="text-sm text-muted-foreground">{section.text}</p>
					</section>
				))}
			</SectionIndexBody>
		</SectionIndex>
	);
}

/** Each link moves focus to a section and keeps its URL available for sharing. */
export const OnThisPage = meta.story({
	render: () => <Guide />,
	play: async ({ canvas, userEvent }) => {
		const first = canvas.getByRole("link", { name: "Accounts" });
		const second = canvas.getByRole("link", { name: "Sessions" });
		await expect(first).toHaveAttribute("aria-current", "location");
		await userEvent.tab();
		await userEvent.tab();
		await expect(second).toHaveFocus();
		const target = canvas.getByRole("heading", { name: "Sessions" }).parentElement;
		await expect(second).toHaveAttribute("href", "#".concat(target?.id ?? ""));
		await expect(second).not.toHaveAttribute("aria-current");
	},
});
export const DarkMode = meta.story({
	render: () => <Guide />,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
