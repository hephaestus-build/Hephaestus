import { useState } from "react";
import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageSectionContext } from "./page-section";
import { PageHeader } from "./PageHeader";
import { ViewManageSwitch } from "./ViewManageSwitch";

const meta = preview.meta({
	component: ViewManageSwitch,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		current: "view",
		view: <a href="?page=people" />,
		manage: <a href="?page=people-manage" />,
	},
	render: (args) => (
		<PageSectionContext
			value={{ title: "People", tabs: null, actions: <ViewManageSwitch {...args} /> }}
		>
			<PageHeader title="People" />
		</PageSectionContext>
	),
});

/** The page that everybody reads. Each part is a link, and the open one is marked as the current page. */
export const View = meta.story({
	play: async ({ canvas, userEvent }) => {
		const nav = within(canvas.getByRole("navigation", { name: "View or manage" }));
		const view = nav.getByRole("link", { name: "View" });
		const manage = nav.getByRole("link", { name: "Manage" });
		await expect(view).toHaveAttribute("aria-current", "page");
		await expect(manage).not.toHaveAttribute("aria-current");
		await expect(manage).toHaveAttribute("href", "?page=people-manage");
		await userEvent.tab();
		await expect(view).toHaveFocus();
		await userEvent.tab();
		await expect(manage).toHaveFocus();
	},
});

/** The same place in the header on the page where the thing is managed. */
export const Manage = meta.story({
	args: { current: "manage" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Manage" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getByRole("link", { name: "View" })).not.toHaveAttribute("aria-current");
	},
});

/** Tabs choose what the page shows, and the switch chooses what the reader does. Both keep their place. */
export const BesideTabs = meta.story({
	render: (args) => (
		<PageSectionContext
			value={{
				title: "Practices",
				tabs: (
					<LineTabsRail
						render={<nav aria-label="Practices" />}
						className="justify-start gap-x-4 gap-y-1"
					>
						<LineTabsLink
							render={
								<a href="#yours" aria-current="page">
									Yours
								</a>
							}
						/>
						<LineTabsLink render={<a href="#workspace">Workspace</a>} />
					</LineTabsRail>
				),
				actions: <ViewManageSwitch {...args} />,
			}}
		>
			<PageHeader title="Practices" />
		</PageSectionContext>
	),
	play: async ({ canvas }) => {
		const tabs = canvas.getByRole("navigation", { name: "Practices" });
		const modes = canvas.getByRole("navigation", { name: "View or manage" });
		await expect(modes.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			tabs.getBoundingClientRect().top,
		);
	},
});

function TwoPages() {
	const [current, setCurrent] = useState<"view" | "manage">("view");
	const link = (page: "view" | "manage") => (
		<a
			href={`?page=${page}`}
			onClick={(event) => {
				event.preventDefault();
				setCurrent(page);
			}}
		/>
	);
	return (
		// Each page of the app renders a header of its own.
		<PageSectionContext
			key={current}
			value={{
				title: "People",
				tabs: null,
				actions: <ViewManageSwitch current={current} view={link("view")} manage={link("manage")} />,
			}}
		>
			<PageHeader title="People" />
		</PageSectionContext>
	);
}

/** A reader who switches by keyboard stays on the part that they pressed, in the header of the new page. */
export const KeepsFocusOverThePageChange = meta.story({
	render: () => <TwoPages />,
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("link", { name: "Manage" }).focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => {
			const manage = canvas.getByRole("link", { name: "Manage" });
			await expect(manage).toHaveAttribute("aria-current", "page");
			await expect(manage).toHaveFocus();
		});
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const title = canvas.getByRole("heading", { level: 1 });
		const modes = canvas.getByRole("navigation", { name: "View or manage" });
		// A short title keeps the switch beside it on a phone too.
		await expect(modes.getBoundingClientRect().top).toBeLessThan(
			title.getBoundingClientRect().bottom,
		);
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
