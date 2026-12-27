import { CircleAlertIcon, TrendingUpIcon } from "lucide-react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import type { StatusDef } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel, settledPopup } from "@/stories/overlay";
import { expectNoOverflowingElement, expectNoPanelOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";
import { levelInfo } from "./level-info";

import { LevelHeader } from "./LevelHeader";

const groupPill = (
	<GroupPill
		size="lg"
		slug="review-ready-work"
		name="Review-ready work"
		icon="eye"
		color="blue"
		srLabel
	/>
);

const NEEDS_ATTENTION: StatusDef = {
	label: "Needs attention",
	icon: CircleAlertIcon,
	badgeVariant: "warning",
	description: "Recent reviews found problems with this practice.",
};

const IMPROVING: StatusDef = {
	label: "Improving",
	icon: TrendingUpIcon,
	badgeVariant: "secondary",
	description: "Recent reviews went better than earlier ones.",
};

const chips = (
	<>
		<StatusBadge def={NEEDS_ATTENTION} />
		<StatusBadge def={IMPROVING} />
	</>
);

/** A summary as wide as a level's own: a ring, a label and a legend of three counts. */
const summary = (
	<div className="inline-flex max-w-full items-center gap-4 rounded-xl border bg-background p-4">
		<div aria-hidden className="size-15 shrink-0 rounded-full border-8 border-muted" />
		<div className="flex min-w-0 flex-1 flex-col gap-1.5">
			<span className="text-xs font-semibold text-muted-foreground">5 practices in this group</span>
			<ul className="grid grid-cols-[max-content] gap-x-4 gap-y-1.5 text-sm sm:grid-cols-[repeat(3,max-content)]">
				<li>3 strengths</li>
				<li>1 developing</li>
				<li>1 not observed</li>
			</ul>
		</div>
	</div>
);

/**
 * The header every detail level wears: the path, then the name with an optional mark leading it,
 * then the standing, then one line of provenance, all in one column so it holds at 320px.
 */
const meta = preview.meta({
	component: LevelHeader,
	parameters: { docs: modalDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	tags: ["autodocs"],
	args: {
		path: { behind: [{ label: "Practice setup", depth: 0 }], onClose: fn() },
		current: "Practice",
		title: "Describe what changed and why",
	},
	argTypes: {
		info: { control: false },
		path: { control: false },
		mark: { control: false },
		chips: { control: false },
		description: { control: false },
		aside: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={{ kind: "practice", id: "describe-what-and-why" }} path={args.path}>
			{(level) => (
				<>
					<LevelHeader {...args} {...level} nested={args.nested ?? level.nested} />
					<DrawerBody>
						<p className="text-sm text-muted-foreground">The level’s body.</p>
					</DrawerBody>
				</>
			)}
		</InLevelStack>
	),
});

export const Plain = meta.story({
	play: async ({ args }) => {
		const panel = within(await settledDrawerPanel());
		// The title names the drawer, and the path's last crumb says what kind of level this is.
		await expectSettledVisible(
			panel.getByRole("heading", { level: 2, name: "Describe what changed and why" }),
		);
		const crumbs = within(panel.getByRole("list", { name: "Path" })).getAllByRole("listitem");
		await expect(crumbs.map((crumb) => crumb.textContent)).toEqual(["Practice setup", "Practice"]);
		await expect(screen.getByRole("dialog")).toHaveAccessibleName("Describe what changed and why");
		// A crumb behind closes the stack down to its depth.
		await userEvent.click(panel.getByRole("button", { name: "Practice setup" }));
		await expect(args.path.onClose).toHaveBeenCalledWith(0);
	},
});

export const WithMark = meta.story({
	args: { mark: groupPill },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const title = panel.getByRole("heading", { level: 2 });
		// The mark leads the title on its row rather than sitting in a column of its own.
		const mark = panel.getByTitle("Review-ready work");
		await expect(precedes(mark, title)).toBe(true);
		await expect(
			Math.abs(mark.getBoundingClientRect().top - title.getBoundingClientRect().top),
		).toBeLessThan(title.getBoundingClientRect().height);
	},
});

/** Text-like status goes below the title, inside its column (`webapp/DESIGN.md` § Panel regions). */
export const WithChipsAndDescription = meta.story({
	args: {
		mark: groupPill,
		chips,
		description: "Pull request",
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const title = panel.getByRole("heading", { level: 2 });
		const badge = panel.getByText("Needs attention");
		const description = panel.getByText("Pull request");
		await expect(precedes(title, badge)).toBe(true);
		await expect(precedes(badge, description)).toBe(true);
		await expect(badge.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			title.getBoundingClientRect().bottom,
		);
		await expect(screen.getByRole("dialog")).toHaveAccessibleDescription("Pull request");
	},
});

/** A picture summary sits beside the title from `sm`. */
export const WithAside = meta.story({
	args: {
		current: "Group",
		title: "Review-ready work",
		mark: groupPill,
		aside: summary,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expectSettledVisible(panel.getByText("5 practices in this group"));
	},
});

const LONG_TITLE =
	"2 issues to tighten in this change, plus one thing worth keeping. The lookup returns the same 404 for a cache miss and for a permission failure, so an operator cannot tell a stale link from a missing grant without reading the query, and the next person debugging a support ticket goes to the logs to work out where it failed.";

/** A long name wraps to three lines at most instead of cutting off on the first; the whole name is its tooltip. */
export const LongTitleWraps = meta.story({
	args: { title: LONG_TITLE },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const heading = panel.getByRole("heading", { level: 2, name: LONG_TITLE });
		await expectSettledVisible(heading);
		await expect(heading).toHaveAttribute("title", LONG_TITLE);
		await expect(getComputedStyle(heading).webkitLineClamp).toBe("3");
		const lineHeight = Number.parseFloat(getComputedStyle(heading).lineHeight);
		// More than one line, and no more than three.
		await expect(heading.clientHeight).toBeGreaterThan(lineHeight * 1.5);
		await expect(heading.clientHeight).toBeLessThanOrEqual(Math.ceil(lineHeight * 3) + 1);
	},
});

export const Loading = meta.story({
	args: { loading: true, mark: undefined },
	play: async () => {
		const panel = await settledDrawerPanel();
		// The drawer is still named while its record loads: by what is loading, not by a blank.
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading practice",
		);
		await expect(within(panel).queryByText("Describe what changed and why")).toBeNull();
		await expect(panel.querySelectorAll('[data-slot="skeleton"]').length).toBeGreaterThan(0);
	},
});

export const Nested = meta.story({
	args: {
		nested: true,
		path: {
			behind: [
				{ label: "Practice reviews", depth: 0 },
				{ label: "Review", depth: 1 },
			],
			onClose: fn(),
		},
		current: "Observation",
		title: "Controllers stay thin",
	},
	play: async () => {
		// Below the top, dismissing returns to the level behind, so the control says Back.
		const panel = within(await settledDrawerPanel());
		await expectSettledVisible(panel.getByRole("button", { name: "Back" }));
		await expect(panel.getByRole("list", { name: "Path" })).toHaveTextContent(
			/Practice reviews.*Review.*Observation/u,
		);
	},
});

export const NarrowViewport = meta.story({
	args: {
		mark: groupPill,
		title: "Keep every controller method thin enough to read without scrolling",
		chips,
		description: "Pull request",
		aside: summary,
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expectNoOverflowingElement(panel);
		// Below `sm` the aside wraps under the title rather than squeezing it into a third column.
		const title = within(panel).getByRole("heading", { level: 2 });
		const aside = within(panel).getByText("5 practices in this group");
		await expect(aside.getBoundingClientRect().top).toBeGreaterThan(
			title.getBoundingClientRect().bottom,
		);
	},
});

/** An explanation beside the title keeps the drawer's accessible name intact. */
export const WithInfo = meta.story({
	args: {
		info: levelInfo({ label: "About this practice", lead: "What the practice asks of your work." }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(screen.getByRole("dialog")).toHaveAccessibleName("Describe what changed and why");
		await userEvent.click(panel.getByRole("button", { name: "About this practice" }));
		await expect(
			within(await settledPopup()).getByText("What the practice asks of your work."),
		).toBeVisible();
		await expect(
			panel.getByRole("heading", { name: "Describe what changed and why" }),
		).toBeVisible();
	},
});
