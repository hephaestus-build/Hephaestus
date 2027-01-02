import { CircleAlertIcon, TrendingUpIcon } from "lucide-react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { DrawerBody } from "@/components/ui/drawer";
import { GroupPill } from "@/domain/learning/GroupPill";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel, settledPopup } from "@/stories/overlay";
import { groupStandingSummary } from "@/stories/practice-level-parts";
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

function inView(element: HTMLElement) {
	const { top, bottom } = element.getBoundingClientRect();
	return top >= 0 && bottom <= window.innerHeight;
}

const meta = preview.meta({
	component: LevelHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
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
						<p className="text-sm text-muted-foreground">
							{args.current === "Group"
								? "Keep request handling separate from business rules."
								: "Describe the change and link the work that prompted it."}
						</p>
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

/** The standing summary sits beside the title when both fit. */
export const WithAside = meta.story({
	args: {
		current: "Group",
		title: "Review-ready work",
		mark: groupPill,
		aside: groupStandingSummary,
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
			"Loading Practice",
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
		current: "Check",
		title: "Controllers stay thin",
	},
	play: async () => {
		// Below the top, dismissing returns to the level behind, so the control says Back.
		const panel = within(await settledDrawerPanel());
		await expectSettledVisible(panel.getByRole("button", { name: "Back" }));
		await expect(panel.getByRole("list", { name: "Path" })).toHaveTextContent(
			/Practice reviews.*Review.*Check/u,
		);
	},
});

export const NarrowViewport = meta.story({
	args: {
		mark: groupPill,
		current: "Group",
		title: "Keep controllers small and business rules easy to test",
		description: "Backend practices",
		aside: groupStandingSummary,
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expectNoOverflowingElement(panel);
		// A panel can fit the viewport and still cut off the last line of the title.
		const title = within(panel).getByRole("heading", { level: 2 });
		await expect(title.scrollHeight).toBeLessThanOrEqual(title.clientHeight + 1);
		const aside = within(panel).getByText("5 practices in this group");
		await expect(aside.getBoundingClientRect().top).toBeGreaterThan(
			title.getBoundingClientRect().bottom,
		);
	},
});

/**
 * A description is one line. When a caller passes more than the panel has room for, the head scrolls
 * under the path row, and the body keeps its room.
 */
export const LongDescriptionOnPhone = meta.story({
	args: {
		mark: groupPill,
		current: "Group",
		title: "Keep controllers small and business rules easy to test",
		chips,
		description: (
			<>
				{[
					"A controller reads the request, calls one service and writes the response.",
					"Business rules stay in services, where a test reaches them without the web layer.",
					"A review looks at each changed controller and says where a rule leaked into it.",
					"It names the method and the rule, and it says what a smaller controller would look like.",
					"Hephaestus counts a change as good when its controllers only translate between HTTP and the service.",
					"The practice does not ask for a rewrite of code that the change did not touch.",
					"A workspace admin can change this text, the examples and the group that the practice belongs to.",
				].map((line) => (
					<p key={line}>{line}</p>
				))}
			</>
		),
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		const head = panel.querySelector<HTMLElement>(
			"[data-slot=drawer-header] [data-slot=scroll-area-viewport]",
		);
		if (head === null) {
			throw new Error("The header has no scrolling head.");
		}
		// The head is a Tab stop only while it overflows, so a keyboard reader can scroll it.
		await waitFor(async () => expect(head).toHaveAttribute("tabindex", "0"));
		await expect(head.scrollHeight).toBeGreaterThan(head.clientHeight);
		// Tab reaches it after the controls of the path row, and the focus line shows where it is.
		within(panel).getByRole("button", { name: "Close" }).focus();
		await userEvent.tab();
		await expect(within(panel).getByRole("button", { name: "Show full path" })).toHaveFocus();
		await userEvent.tab();
		await expect(head).toHaveFocus();
		await expect(head.matches(":focus-visible")).toBe(true);
		await expect(getComputedStyle(head).outlineStyle).toBe("solid");
		await expect(getComputedStyle(head).outlineWidth).toBe("2px");
		// Native keys are sent by the browser runner, since synthetic key events cannot scroll.
		if (Reflect.has(globalThis, "__vitest_browser__")) {
			const { userEvent: browserUser } = await import("vite-plus/test/browser/context");
			await browserUser.keyboard("{ArrowDown}");
			await waitFor(() => {
				void expect(head.scrollTop).toBeGreaterThan(0);
			});
		}
		await expect(inView(within(panel).getByRole("button", { name: "Close" }))).toBe(true);
		await expect(
			inView(within(panel).getByText("Keep request handling separate from business rules.")),
		).toBe(true);
		await expectNoPanelOverflow(panel);
		await expectNoOverflowingElement(panel);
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
