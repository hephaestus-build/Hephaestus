import { FilterIcon, PanelRightOpenIcon } from "lucide-react";
import { expect, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { GitHubIcon } from "@/stories/tool-marks";

import { placeLevel } from "./level-kinds";
import { type LevelAction, LevelActions } from "./LevelActions";
import type { PersonIdentity } from "./person-header-parts";
import { PersonPageHeader } from "./PersonPageHeader";
import { WorkLevelLink } from "./WorkLevelLink";

const GITHUB = { name: "GitHub", mark: GitHubIcon };

const PERSON_ACTIONS: LevelAction[] = [
	{ label: "Work by Ilse Brandvold", icon: FilterIcon, render: <a href="#work" /> },
	{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
];

/** A maintainer of the Tidewater workspace. */
const ILSE: PersonIdentity = {
	name: "Ilse Brandvold",
	avatarUrl: storyAvatar(1),
	accounts: [
		{ provider: "GITHUB", name: "ilse-brandvold", href: "https://github.example/ilse-brandvold" },
		{
			provider: "GITLAB",
			name: "ilse-brandvold",
			href: "https://gitlab.example.edu/ilse-brandvold",
		},
		{ provider: "SLACK", name: "@ilse", href: "https://tidewater.slack.example/team/ilse" },
		{ provider: "OUTLINE", name: "ilse-brandvold" },
		{ provider: "FIGMA", name: "ilse-brandvold" },
	],
	places: ["ingest", "maintainers", "release-captains", "course/ws26/teams"].map((name) => ({
		name,
		link: <WorkLevelLink level={placeLevel(name)} />,
	})),
	lastEvent: hoursBefore(2),
	isYou: true,
};

const meta = preview.meta({
	component: PersonPageHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		...ILSE,
		back: <PageBackLink render={<a href="#people" />}>People</PageBackLink>,
		actions: (
			<LevelActions
				tool={{ ...GITHUB, href: "https://github.example/ilse-brandvold" }}
				actions={PERSON_ACTIONS.slice(0, 1)}
			/>
		),
	},
	argTypes: { back: { control: false }, actions: { control: false } },
});

/** The same parts as the level, in the same order: face and name, then the facts. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const name = canvas.getByRole("heading", { level: 1, name: /Ilse Brandvold/u });
		await expect(name).toBeVisible();
		await expect(canvas.getByText("You")).toBeVisible();
		const [accounts] = canvas.getAllByText("+2");
		await expect(accounts).toHaveTextContent("+2 more accounts");
		// The name and the facts are about a person, so the page tools do not read them.
		await expect(within(name).getByText("Ilse Brandvold")).toHaveAttribute("data-agent-hidden");
		await expect(canvas.getByText("@ilse").closest("[data-agent-hidden]")).not.toBeNull();
	},
});

export const LongNames = meta.story({
	args: {
		name: "Dr. Henrike von Löwenstein-Aschenbach zu Lichtenfels und Wartenberg-Roth, geborene Schönau",
		isYou: false,
		accounts: [
			{ provider: "GITHUB", name: "henrike-von-loewenstein-aschenbach" },
			{ provider: "GITLAB", name: "hvla", host: "gitlab.example.edu" },
			{ provider: "SLACK", name: "@henrike" },
			...["OUTLINE", "FIGMA"].flatMap((provider) =>
				["hvla", "henrike.loewenstein"].map((name) => ({ provider, name })),
			),
		],
		places: [
			"course/ws26/teams/team-05-pier-planner",
			"ui-accessibility-and-internationalization",
			"tidewater",
			"tidewater-docs",
		].map((name) => ({ name })),
		placesLabel: "Repositories",
		lastEvent: daysBefore(41),
	},
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("+2")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Loading person");
		await expect(canvas.queryByText("Ilse Brandvold")).toBeNull();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("Accounts")).toBeVisible();
		await expect(canvas.getByText("Last activity")).toBeVisible();
	},
});
