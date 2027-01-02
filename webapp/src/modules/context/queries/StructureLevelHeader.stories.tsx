import { ArchiveIcon, FolderGit2Icon, LockIcon, UsersRoundIcon } from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";
import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import { GitHubIcon, GitLabIcon } from "@/stories/tool-marks";

import { structureLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import {
	LevelActions,
	type LevelActionsProps,
} from "@/modules/context/queries/levels/LevelActions";
import type { StructureIdentity } from "./structure-header-parts";
import { StructureLevelHeader } from "./StructureLevelHeader";

const TEAM = structureLevel("github.team.ingest");
const GITHUB = { name: "GitHub", mark: GitHubIcon };

const showOnly = fn();
const PLACE_ACTIONS = {
	work: <a href="#work" />,
	only: { kind: "team", onSelect: showOnly },
} satisfies LevelActionsProps;

/** The team that a lead looks at before the weekly meeting. */
const INGEST: StructureIdentity = {
	structure: { name: "ingest", icon: UsersRoundIcon, mark: GitHubIcon },
	kind: "Team",
	parents: [
		{
			key: "github.organization.tidewater",
			name: "tidewater-project",
			link: <WorkLevelLink level={structureLevel("github.organization.tidewater")} />,
		},
	],
	people: 6,
	openWork: 37,
	lastEvent: minutesBefore(14),
};

const meta = preview.meta({
	component: StructureLevelHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ label: "Work", depth: 0 }], onClose: fn() },
		...INGEST,
		actions: (
			<LevelActions
				{...PLACE_ACTIONS}
				tool={{ ...GITHUB, href: "https://github.example/orgs/tidewater-project/teams/ingest" }}
			/>
		),
	},
	argTypes: {
		path: { control: false },
		structure: { control: false },
		parents: { control: false },
		state: { control: false },
		actions: { control: false },
		aside: { control: false },
		step: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={TEAM} path={args.path}>
			{(level) => (
				<>
					<StructureLevelHeader {...args} {...level} />
					<DrawerBody />
				</>
			)}
		</InLevelStack>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const name = panel.getByRole("heading", { level: 2, name: "ingest" });
		await expectSettledVisible(name);
		// The name comes first. That it is a team, and where the team sits, follow it.
		const kind = panel.getAllByText("Team").at(-1);
		if (kind === undefined) {
			throw new Error("The header does not say that this is a team.");
		}
		await expect(name.compareDocumentPosition(kind)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(panel.getByRole("list", { name: "Location" })).toHaveTextContent(
			"tidewater-project",
		);
		// The last crumb is the tool's word: a team.
		await expect(panel.getByRole("list", { name: "Path" })).toHaveTextContent(/Work.*Team/u);
		await expect(panel.getByText("6 people")).toBeVisible();
		// A team is not a person, so the page tools read its name.
		await expect(name.closest("[data-agent-hidden]")).toBeNull();
	},
});

/** A project five groups deep in GitLab, archived and private, with a name that wraps. */
export const DeepNesting = meta.story({
	args: {
		structure: {
			name: "tide-gauge-readings-of-the-northern-archipelago-and-harbour-closures-winter-term-2026",
			icon: FolderGit2Icon,
			mark: GitLabIcon,
		},
		kind: "Project",
		parents: ["course", "ws26", "teams", "team-05-pier-planner", "imports"].map(
			(name, depth, all) => ({
				key: all.slice(0, depth + 1).join("/"),
				name,
				link: (
					<WorkLevelLink
						level={structureLevel(`gitlab.group.${all.slice(0, depth + 1).join("/")}`)}
					/>
				),
			}),
		),
		state: (
			<>
				<Badge variant="outline">
					<LockIcon aria-hidden />
					Private
				</Badge>
				<Badge variant="warning">
					<ArchiveIcon aria-hidden />
					Archived
				</Badge>
			</>
		),
		people: 1204,
		openWork: 0,
		lastEvent: daysBefore(400),
		actions: (
			<LevelActions
				{...PLACE_ACTIONS}
				tool={{
					name: "GitLab",
					mark: GitLabIcon,
					href: "https://gitlab.example.edu/course/ws26/teams/team-05-pier-planner/imports/readings",
				}}
			/>
		),
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByText("1,204 people")).toBeVisible();
		await expect(within(panel).getByText("Archived")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading Team",
		);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByText("Open work")).toBeVisible();
		// The actions keep their order as icons, and each icon has its words as its name.
		await expect(within(panel).getByRole("link", { name: "Work" })).toBeVisible();
		await expect(within(panel).getByRole("button", { name: "Show only this team" })).toBeVisible();
		await expect(within(panel).getByRole("link", { name: /^Open in GitHub/u })).toBeVisible();
	},
});

export const PhoneDeepNesting = meta.story({
	...DeepNesting.input,
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});
