import {
	CopyIcon,
	HourglassIcon,
	MessagesSquareIcon,
	PanelRightOpenIcon,
	TagIcon,
} from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";

import { listLevel, personLevel, placeLevel } from "./level-kinds";
import { LevelActions } from "./LevelActions";
import { ListLevelHeader } from "./ListLevelHeader";
import { WorkLevelLink } from "./WorkLevelLink";

const LIST = listLevel("lane=review&older=3d&where=gh:a/tidewater");

const meta = preview.meta({
	component: ListLevelHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ label: "Work", depth: 0 }], onClose: fn() },
		mark: HourglassIcon,
		title: "Review requested, longer than 3 days",
		count: { value: 4, noun: { one: "pull request", many: "pull requests" } },
		narrowedTo: {
			kind: "place",
			name: "tidewater",
			link: <WorkLevelLink level={placeLevel("gh:a/tidewater")} />,
		},
		period: "This week",
		actions: (
			<LevelActions
				actions={[
					{ label: "Copy link", icon: CopyIcon, onSelect: fn() },
					{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
				]}
			/>
		),
	},
	argTypes: {
		path: { control: false },
		mark: { control: false },
		actions: { control: false },
		aside: { control: false },
		step: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={LIST} path={args.path}>
			{(level) => (
				<>
					<ListLevelHeader {...args} {...level} />
					<DrawerBody />
				</>
			)}
		</InLevelStack>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const title = panel.getByRole("heading", {
			level: 2,
			name: "Review requested, longer than 3 days",
		});
		await expectSettledVisible(title);
		await expect(panel.getByText("4 pull requests")).toBeVisible();
		await expect(panel.getByRole("link", { name: "tidewater" })).toBeVisible();
		// The list is work of people, so the page tools read neither its title nor its facts.
		await expect(title).toHaveAttribute("data-agent-hidden");
		await expect(panel.getByText("4 pull requests").closest("[data-agent-hidden]")).not.toBeNull();
	},
});

/** A release is a list: its tag is the mark, and one merge request is "1 merge request". */
export const Release = meta.story({
	args: {
		mark: TagIcon,
		title: "Released in v4.2.4",
		count: { value: 1, noun: { one: "merge request", many: "merge requests" } },
		narrowedTo: {
			kind: "place",
			name: "tidewater-ui",
		},
		period: "1 to 7 February",
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("1 merge request")).toBeVisible();
	},
});

/** One person's work of one kind. The place is in the path, and the person takes its fact. */
export const ByPerson = meta.story({
	args: {
		mark: MessagesSquareIcon,
		title: "Code reviews",
		count: { value: 12, noun: { one: "pull request", many: "pull requests" } },
		narrowedTo: {
			kind: "person",
			name: "Ilse Brandvold",
			link: <WorkLevelLink level={personLevel("p1")} />,
		},
		period: "Last 30 days",
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("link", { name: "Ilse Brandvold" })).toBeVisible();
		await expect(panel.queryByRole("link", { name: "tidewater" })).not.toBeInTheDocument();
	},
});

export const LongNames = meta.story({
	args: {
		title: "Opened by somebody outside the team, in review for longer than 14 days, with no answer",
		count: { value: 12_480, noun: { one: "merge request", many: "merge requests" } },
		narrowedTo: {
			kind: "place",
			name: "course/ws26/teams/team-05-pier-planner/imports/tide-gauge-readings-of-the-northern-archipelago",
		},
		period: "1 January to 29 December",
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByText("12,480 merge requests")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent("Loading");
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByText("Period")).toBeVisible();
	},
});
