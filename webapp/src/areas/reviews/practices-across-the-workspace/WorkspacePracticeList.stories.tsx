import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { seminarCourse, studioCourse } from "#screenshot-story";

import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ACROSS_WORKSPACE,
	ACROSS_WORKSPACE_TILES,
	split as standingSplit,
} from "@/stories/practices-across-the-workspace-story-data";

import { ITEM_KIND } from "@/lib/item-kinds";
import { PracticesAcrossTheWorkspacePage } from "./PracticesAcrossTheWorkspacePage";
import { WorkspacePracticeList } from "./WorkspacePracticeList";

const meta = preview.meta({
	component: WorkspacePracticeList,
	parameters: { layout: "padded" },
	args: {
		search: "",
		onSearch: fn(),
		hasFilters: false,
		onReset: fn(),
		state: {
			status: "ready",
			groups: [
				{
					group: null,
					rows: [
						{
							id: "214",
							name: "State how to verify the change",
							link: (
								<InlineLink href="/w/orbit/practices/214">
									State how to verify the change
								</InlineLink>
							),
							description: "Give reviewers the steps they need to check your change.",
							split: standingSplit(1, 2, 3, 1),
						},
						{
							id: "226",
							name: "Include tests with the change",
							link: (
								<InlineLink href="/w/orbit/practices/226">Include tests with the change</InlineLink>
							),
							description: "Test the new behavior in the same change.",
							split: standingSplit(0, 1, 1, 0),
						},
					],
				},
			],
		},
	},
});

export const Member = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "Include tests with the change" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Manage" })).toBeNull();
		await userEvent.type(canvas.getByRole("searchbox", { name: "Search practices" }), "t");
		await expect(args.onSearch).toHaveBeenCalledWith("t");
	},
});

export const MemberPhone = meta.story({ globals: { viewport: { value: "phone390" } } });

export const Admin = meta.story({
	args: {
		actions: (
			<>
				<Button variant="outline">Manage</Button>
				<Button>Add practice</Button>
			</>
		),
	},
});

export const Manage = meta.story({
	args: {
		backTo: <a href="/w/orbit/practices" />,
		actions: <Button>Add practice</Button>,
		editing: (
			<div>
				<Button variant="outline" size="sm">
					Order practices
				</Button>
			</div>
		),
		state: {
			status: "ready",
			groups: groupsOf(studioCourse).map((group) => ({
				...group,
				rows: group.rows.map((row) => ({
					...row,
					selection: { checked: false, onChange: fn() },
					sending: "Automatic",
					version: "Version 7",
				})),
			})),
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Manage practices" })).toBeVisible();
		await expect(canvas.getAllByRole("columnheader", { name: "Practice" })).toHaveLength(1);
		const first = canvas.getAllByRole("button", { expanded: true })[0];
		if (!first) {
			throw new Error("Missing practice group");
		}
		await userEvent.click(first);
		await expect(first).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(first);
		await expect(first).toHaveAttribute("aria-expanded", "true");
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Empty = meta.story({ args: { state: { status: "ready", groups: [] } } });

export const NoMatches = meta.story({
	args: { search: "write", hasFilters: true, state: { status: "ready", groups: [] } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(args.onReset).toHaveBeenCalledOnce();
	},
});

export const ReadError = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});

function groupsOf(course: typeof studioCourse) {
	return course.groups.map((group) => ({
		group,
		split: standingSplit(0, 1, 1, 0),
		rows: course.practices
			.filter((practice) => practice.group.slug === group.slug)
			.map((practice) => ({
				id: practice.slug,
				name: practice.name,
				kind: practice.itemKind,
				link: <InlineLink href={`#${practice.slug}`}>{practice.name}</InlineLink>,
			})),
	}));
}

export const BoardsOnly = meta.story({
	args: { state: { status: "ready", groups: groupsOf(studioCourse) } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Board", { exact: true }).length).toBeGreaterThan(0);
		await expect(canvas.queryByText("Pull requests", { exact: false })).not.toBeInTheDocument();
	},
});
export const DocumentsOnly = meta.story({
	args: { state: { status: "ready", groups: groupsOf(seminarCourse) } },
	globals: { viewport: { value: "phone390" } },
});

const readingGroups = ACROSS_WORKSPACE.groups.map((group, index) => ({
	group: {
		slug: group.groupSlug,
		name: group.groupName,
		icon: group.groupIcon,
		color: group.groupColor,
	},
	split: group.split,
	yourStanding: group.yourStanding ?? undefined,
	rows: group.practices.map(({ practiceName, practiceSlug, split, yourStanding }, position) => {
		const id = String(210 + index * 10 + position);
		const weeks = [0, 1, 2, 3].map((week) => {
			const met = 2 + ((index * 4 + position + week * (position + 1)) % 10);
			return {
				start: new Date(Date.UTC(2026, 2, 2 + week * 7)),
				met,
				notMet: 12 - met,
				doesNotApply: week % 2,
				couldNotDetermine: index === 1 && position === 0 ? 5 : week % 3,
			};
		});
		const results = { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 };
		for (const week of weeks) {
			results.met += week.met;
			results.notMet += week.notMet;
			results.doesNotApply += week.doesNotApply;
			results.couldNotDetermine += week.couldNotDetermine;
		}
		return {
			id,
			name: practiceName,
			kind: index === 0 ? ITEM_KIND.pullRequestReview : ITEM_KIND.pullRequest,
			link: <InlineLink href={`/w/orbit/practices/${id}`}>{practiceName}</InlineLink>,
			split,
			yourStanding: yourStanding ?? undefined,
			outcomes: {
				workspaceSlug: "orbit",
				practiceSlug,
				weeks,
				label: "30 days",
				period: {
					from: new Date("2026-03-01T00:00:00Z"),
					to: new Date("2026-03-31T00:00:00Z"),
					reviews: {
						practiceSlug,
						practiceName,
						results,
						resultsMarkedIncorrect: 0,
						group: null,
						feedback: null,
					},
				},
			},
		};
	}),
}));
export const ResultsByWeek = meta.story({
	args: {
		resultsLabel: "30 days",
		state: { status: "ready", groups: readingGroups },
		comparison: (
			<PracticesAcrossTheWorkspacePage
				embedded
				state={{ status: "ready", overview: ACROSS_WORKSPACE }}
				tiles={{ status: "ready", tiles: ACROSS_WORKSPACE_TILES }}
				window="DAYS_30"
				onWindowChange={fn()}
				onOpenGroup={fn()}
			/>
		),
		actions: (
			<>
				<Button variant="ghost" size="sm" render={<a href="/w/orbit/practices/results" />}>
					Results by practice
				</Button>
				<Button variant="ghost" size="sm" render={<a href="/w/orbit/practices/calibration" />}>
					Calibration
				</Button>
				<Button variant="outline" size="sm" render={<a href="/w/orbit/practices/manage" />}>
					Manage
				</Button>
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const [week] = canvas.getAllByRole("button", { name: /^Weekly results for /u });
		if (!week) {
			throw new Error("Missing practice results");
		}
		await userEvent.click(week);
		const first = await screen.findByRole("link", { name: /, 2 met results$/u });
		await expect(first.getAttribute("href")).toContain("2026-03-02");
		await expect(first.getAttribute("href")).toContain("2026-03-08");
		await userEvent.keyboard("{Escape}");
		await expect(canvas.getAllByRole("columnheader", { name: "Met by week" })).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: "Manage" })).toHaveAttribute(
			"href",
			"/w/orbit/practices/manage",
		);
	},
});
