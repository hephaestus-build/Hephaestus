import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { InfoTip } from "@/components/patterns/content/InfoTip";
import { Button } from "@/components/ui/button";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { Section } from "./Section";
import { forgetSectionFold } from "./section-folds";

const meta = preview.meta({
	component: Section,
	parameters: { layout: "padded" },
	args: {
		title: "Review guidance",
		description: "What the reviewer looks for, and what the author should have written.",
		children: <p className="text-sm">Section body.</p>,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// Resolving by role AND name is the assertion: `region` only takes a name from
		// `aria-labelledby`, so this fails unless the component wired the heading to the section.
		canvas.getByRole("region", { name: "Review guidance" });
	},
});

export const Sizes = meta.story({
	render: (args) => (
		<div className="space-y-8">
			<Section {...args} size="lg" title="Large — a section of a practice surface" />
			<Section {...args} size="md" title="Medium — a section of an admin page" />
			<Section {...args} size="sm" title="Small — a subsection inside a panel" />
		</div>
	),
});

export const WithActions = meta.story({
	args: { actions: <Button size="sm">Add practice</Button> },
});

export const NestedLevel = meta.story({
	args: { level: 3, size: "sm", title: "A subsection" },
	play: async ({ canvas }) => {
		// A section inside a section is an h3, so the document outline stays truthful.
		await expect(canvas.getByRole("heading", { level: 3, name: "A subsection" })).toBeVisible();
	},
});

export const TitleOnly = meta.story({
	args: { description: undefined },
});

export const LongContent = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
	args: {
		title: "Documentation in hephaestus-build/developer_experience_release_automation",
		description:
			"Practices cover how a team records the reasoning behind a change. They keep operational runbooks current. They make the resulting knowledge findable long after the original authors have moved on.",
		actions: <Button size="sm">Review 12 practices</Button>,
	},
});

/**
 * An admin page's long section folds: its heading becomes a button that says whether it is open, and
 * the choice stays in this browser. Open by default.
 */
export const Foldable = meta.story({
	args: { foldKey: "story:foldable" },
	beforeEach: () => {
		forgetSectionFold("story:foldable");
		return () => forgetSectionFold("story:foldable");
	},
	play: async ({ canvas, userEvent }) => {
		// Still a heading of the region, with the button inside it.
		canvas.getByRole("region", { name: "Review guidance" });
		const fold = canvas.getByRole("button", { name: "Review guidance" });
		await expect(fold).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.getByText("Section body.")).toBeVisible();
		const body = canvas.getByText("Section body.");
		await expect(fold).toHaveAttribute("aria-controls", body.parentElement?.id);
		await userEvent.click(fold);
		await expect(fold).toHaveAttribute("aria-expanded", "false");
		await expect(body).not.toBeVisible();
		// The description stays, so a folded section still says what it holds.
		await expect(
			canvas.getByText("What the reviewer looks for, and what the author should have written."),
		).toBeVisible();
		await expect(window.localStorage.getItem("hephaestus:section-folded:story:foldable")).toBe(
			"true",
		);
		await userEvent.keyboard("{Enter}");
		await expect(body).toBeVisible();
		await expect(fold).toHaveAttribute("aria-expanded", "true");
	},
});

/** The explanation stays outside the section heading and does not change its name. */
export const WithInfo = meta.story({
	args: { info: <InfoTip label="About review guidance">What a review checks.</InfoTip> },
	play: async ({ canvas, userEvent }) => {
		const heading = canvas.getByRole("heading", { name: "Review guidance" });
		await expect(heading).toBeVisible();
		await expect(within(heading).queryByRole("button")).toBeNull();
		await expect(canvas.getByRole("region", { name: "Review guidance" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "About review guidance" }));
		await expect(within(await settledPopup()).getByText("What a review checks.")).toBeVisible();
	},
});

/** A nested group can have a quieter heading without losing its place in the outline. */
export const Label = meta.story({
	args: {
		size: "label",
		level: 3,
		title: "Current feedback",
		description: undefined,
		children: <p className="text-sm">Explain why the fix needs a new dependency.</p>,
	},
	play: async ({ canvas }) => {
		const group = canvas.getByRole("region", { name: "Current feedback" });
		await expect(
			within(group).getByRole("heading", { level: 3, name: "Current feedback" }),
		).toBeVisible();
		await expect(group).toHaveTextContent("Explain why the fix needs a new dependency.");
	},
});
