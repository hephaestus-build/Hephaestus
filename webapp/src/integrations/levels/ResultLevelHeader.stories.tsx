import { GitPullRequestIcon, MessagesSquareIcon, PanelRightOpenIcon } from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { itemLevel, resultLevel } from "./level-kinds";
import { LevelActions } from "./LevelActions";
import { ResultLevelHeader } from "./ResultLevelHeader";
import { WorkLevelLink } from "./WorkLevelLink";

const PULL = itemLevel("1134");
const RESULT = resultLevel("275429a3");
const PULL_TITLE = "Show station groups on the map view #775";

const meta = preview.meta({
	component: ResultLevelHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: {
			behind: [
				{ label: "Work", depth: 0 },
				{ label: "#775", depth: 1, personal: true },
			],
			onClose: fn(),
		},
		nested: true,
		practice: "Link the issue",
		state: <StatusBadge def={OUTCOME_DEFS.NOT_MET} />,
		item: {
			label: PULL_TITLE,
			icon: GitPullRequestIcon,
			link: <WorkLevelLink level={PULL} />,
		},
		when: minutesBefore(2),
		actions: (
			<LevelActions
				actions={[{ label: "Open review", icon: PanelRightOpenIcon, render: <a href="#review" /> }]}
			/>
		),
	},
	argTypes: {
		path: { control: false },
		state: { control: false },
		item: { control: false },
		actions: { control: false },
		aside: { control: false },
		step: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={RESULT} path={args.path}>
			{(level) => (
				<>
					<ResultLevelHeader {...args} {...level} nested={args.nested ?? level.nested} />
					<DrawerBody />
				</>
			)}
		</InLevelStack>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const practice = panel.getByRole("heading", { level: 2, name: "Link the issue" });
		await expectSettledVisible(practice);
		await expect(panel.getByText("Not met")).toBeVisible();
		const work = panel.getByRole("link", { name: PULL_TITLE });
		// A result is about a person's work, so the page tools read neither its name nor its facts.
		await expect(practice).toHaveAttribute("data-agent-hidden");
		await expect(work.closest("[data-agent-hidden]")).not.toBeNull();
	},
});

/** A result on a thread: the work has the mark of its kind, and the result is some days old. */
export const OnAThread = meta.story({
	args: {
		practice: "Answer a question where it was asked",
		state: <StatusBadge def={OUTCOME_DEFS.MET} />,
		item: {
			label: "Why do we keep the offline queue in SQLite?",
			icon: MessagesSquareIcon,
		},
		when: daysBefore(3),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Met")).toBeVisible();
		// Work without a level to open is plain text.
		await expect(panel.queryByRole("link", { name: /^Why do we keep/u })).toBeNull();
	},
});

export const LongNames = meta.story({
	args: {
		practice:
			"Describe what the change does, why it is needed, and how a reviewer can check that it works",
		item: {
			label:
				"java.lang.IllegalStateException: Reading batch 4f9c01 for station NORDHAVN-EAST-PIER-17 could not be committed because the batch is larger than 10,000 rows #413",
			icon: GitPullRequestIcon,
		},
	},
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading review result",
		);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByText("Recorded")).toBeVisible();
	},
});
