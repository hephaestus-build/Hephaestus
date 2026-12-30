import {
	ArchiveIcon,
	FilterIcon,
	FolderGit2Icon,
	LockIcon,
	PanelRightOpenIcon,
	UsersRoundIcon,
} from "lucide-react";
import { expect } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { Badge } from "@/components/ui/badge";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import { GitHubIcon, GitLabIcon } from "@/stories/tool-marks";

import { placeLevel } from "./level-kinds";
import { type LevelAction, LevelActions } from "./LevelActions";
import type { PlaceIdentity } from "./place-header-parts";
import { PlacePageHeader } from "./PlacePageHeader";
import { WorkLevelLink } from "./WorkLevelLink";

const GITHUB = { name: "GitHub", mark: GitHubIcon };

const PLACE_ACTIONS: LevelAction[] = [
	{ label: "Show only this team", icon: FilterIcon, render: <a href="#where" /> },
	{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
];

/** The team that a lead looks at before the weekly meeting. */
const INGEST: PlaceIdentity = {
	place: { name: "ingest", icon: UsersRoundIcon, mark: GitHubIcon },
	kind: "Team",
	parents: [
		{
			key: "gh:a",
			name: "tidewater-project",
			link: <WorkLevelLink level={placeLevel("gh:a")} />,
		},
	],
	people: 6,
	openWork: 37,
	lastEvent: minutesBefore(14),
};

const meta = preview.meta({
	component: PlacePageHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		...INGEST,
		back: <PageBackLink render={<a href="#work" />}>Work</PageBackLink>,
		actions: (
			<LevelActions
				tool={{ ...GITHUB, href: "https://github.example/orgs/tidewater-project/teams/ingest" }}
				actions={PLACE_ACTIONS.slice(0, 1)}
			/>
		),
	},
	argTypes: {
		place: { control: false },
		parents: { control: false },
		state: { control: false },
		back: { control: false },
		actions: { control: false },
	},
});

/** The same parts as the level, in the same order: the name first, then what and where it is. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const name = canvas.getByRole("heading", { level: 1, name: /ingest/u });
		await expect(name).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Location" })).toHaveTextContent(
			"tidewater-project",
		);
		await expect(canvas.getByText("6 people")).toBeVisible();
		// A place is not a person, so the page tools read its name and its facts.
		await expect(name.closest("[data-agent-hidden]")).toBeNull();
		await expect(canvas.getByText("6 people").closest("[data-agent-hidden]")).toBeNull();
	},
});

export const DeepNesting = meta.story({
	args: {
		place: {
			name: "tide-gauge-readings-of-the-northern-archipelago-and-harbour-closures-winter-term-2026",
			icon: FolderGit2Icon,
			mark: GitLabIcon,
		},
		kind: "Project",
		parents: ["course", "ws26", "teams", "team-05-pier-planner", "imports"].map(
			(name, depth, all) => ({
				key: all.slice(0, depth + 1).join("/"),
				name,
				link: <WorkLevelLink level={placeLevel(`gl:${all.slice(0, depth + 1).join("/")}`)} />,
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
		actions: undefined,
	},
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("Archived")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Loading team");
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("Open work")).toBeVisible();
	},
});
