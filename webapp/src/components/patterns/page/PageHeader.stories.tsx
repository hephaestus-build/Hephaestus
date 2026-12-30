import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { ItemReference } from "@/integrations/items/ItemReference";
import { withStandardPage } from "@/stories/decorators";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageSectionContext } from "./page-section";
import { PageHeader } from "./PageHeader";

const sectionTabs = (
	<LineTabsRail render={<nav aria-label="Settings" />} className="justify-start gap-x-4 gap-y-1">
		<LineTabsLink render={<a href="#general">General</a>} />
		<LineTabsLink render={<a href="#onboarding">Member onboarding</a>} />
		<LineTabsLink
			render={
				<a href="#audit" aria-current="page">
					Audit log
				</a>
			}
		/>
	</LineTabsRail>
);

const meta = preview.meta({
	component: PageHeader,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		title: "Settings",
		description: "Choose which features workspace members can use.",
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const title = canvas.getByRole("heading", { level: 1 });
		const description = canvas.getByText("Choose which features workspace members can use.");
		await expect(getComputedStyle(title).fontFamily).toBe(getComputedStyle(description).fontFamily);
	},
});

export const Repository = meta.story({
	args: {
		title: (
			<ItemReference
				to={exampleReference({
					provider: "GITLAB",
					kind: "scm.repository",
					id: "42",
					path: "platform/billing-service",
				})}
				level="placed"
				interactive={false}
			/>
		),
		description: "Review report",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(
			"platform/billing-service",
		);
	},
});

export const WithAction = meta.story({
	args: {
		actions: <Button variant="outline">Manage access</Button>,
	},
});

/** A text that a reader opens from outside the task: the title and its lead over the column of text. */
export const Document = meta.story({
	args: {
		variant: "document",
		title: "Accessibility",
		description: "How to report a barrier, and which ones we know.",
	},
});

/** On a tab of a sidebar entry, the entry gives the title and the page's guidance follows the tabs. */
export const InSection = meta.story({
	args: {
		title: "Settings: Audit log",
		description: "See who changed the workspace and when.",
		actions: <Button variant="outline">Export</Button>,
	},
	decorators: [
		(Story) => (
			<PageSectionContext value={{ title: "Settings", tabs: sectionTabs }}>
				<Story />
			</PageSectionContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(/^Settings$/u);
		await expect(canvas.getByRole("link", { current: "page" })).toHaveTextContent("Audit log");
	},
});

export const InSectionMobile = meta.story({
	args: InSection.input.args,
	decorators: InSection.input.decorators,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const LongContent = meta.story({
	args: {
		back: <PageBack parent={{ path: "/", name: "Settings" }} />,
		title: "Practice review settings for a workspace with a long display name",
		description:
			"Review changes to hephaestus-build/workspace_practice_release_comparison_with_uninterrupted_identifiers_for_the_catalog.",
		actions: <Button variant="outline">Manage review access</Button>,
	},
	parameters: {
		chromatic: { viewports: [320, 768, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const back = canvas.getByRole("link", { name: "Back to Settings" }).getBoundingClientRect();
		const title = canvas.getByRole("heading", { level: 1 }).getBoundingClientRect();
		const summary = canvas.getByText(/^Review changes/u).getBoundingClientRect();
		const action = canvas
			.getByRole("button", { name: "Manage review access" })
			.getBoundingClientRect();
		await expect(back.bottom).toBeLessThan(title.top);
		await expect(title.left).toBe(summary.left);
		await expect(action.top).toBeGreaterThan(summary.bottom);
	},
});
