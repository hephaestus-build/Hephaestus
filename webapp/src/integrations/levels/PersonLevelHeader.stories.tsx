import { FilterIcon, PanelRightOpenIcon } from "lucide-react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { GitHubIcon } from "@/stories/tool-marks";

import { personLevel, placeLevel } from "./level-kinds";
import { type LevelAction, LevelActions } from "./LevelActions";
import type { PersonIdentity } from "./person-header-parts";
import { PersonLevelHeader } from "./PersonLevelHeader";
import { WorkLevelLink } from "./WorkLevelLink";

const PERSON = personLevel("p1");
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

const LONG_NAME =
	"Annelise-Katharina Maria Theresia von Hohenberg-Schönau zu Lichtenfels und Wartenberg-Roth";

const meta = preview.meta({
	component: PersonLevelHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ label: "People", depth: 0 }], onClose: fn() },
		...ILSE,
		// The first row of the people list: no row before it.
		step: { noun: "person", next: <WorkLevelLink level={personLevel("p3")} /> },
		actions: (
			<LevelActions
				tool={{ ...GITHUB, href: "https://github.example/ilse-brandvold" }}
				actions={PERSON_ACTIONS}
			/>
		),
	},
	argTypes: {
		path: { control: false },
		actions: { control: false },
		aside: { control: false },
		step: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={PERSON} path={args.path}>
			{(level) => (
				<>
					<PersonLevelHeader {...args} {...level} />
					<DrawerBody />
				</>
			)}
		</InLevelStack>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const name = panel.getByRole("heading", { level: 2, name: "Ilse Brandvold" });
		await expectSettledVisible(name);
		// A person has no state: the only badge says that the record is the reader's own.
		await expect(panel.getByText("You")).toBeVisible();
		// The first three of five accounts. The number opens the rest, also by touch.
		await expect(panel.getByText("@ilse")).toBeVisible();
		await expect(panel.getByRole("button", { name: "2 more memberships" })).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "2 more accounts" }));
		const rest = within(await screen.findByRole("dialog", { name: "2 more accounts" }));
		await expect(rest.getAllByRole("listitem")).toHaveLength(2);
		// The popover stands outside the header, and the page tools do not read it either.
		await expect(rest.getAllByRole("listitem")[0]?.closest("[data-agent-hidden]")).not.toBeNull();
		await userEvent.keyboard("{Escape}");
		// The name and the facts are about a person, so the page tools do not read them.
		await expect(name).toHaveAttribute("data-agent-hidden");
		await expect(panel.getByText("@ilse").closest("[data-agent-hidden]")).not.toBeNull();
		await expect(screen.getByRole("dialog")).toHaveAccessibleName("Ilse Brandvold");
	},
});

/** An account that no member has connected says so, and says what that means on hover or focus. */
export const NotConnected = meta.story({
	args: {
		name: "tidewater-ci[bot]",
		avatarUrl: undefined,
		accounts: [{ provider: "GITHUB", name: "tidewater-ci[bot]" }],
		places: [{ name: "tidewater", link: <WorkLevelLink level={placeLevel("gh:a/tidewater")} /> }],
		placesLabel: "Repositories",
		isYou: false,
		unlinked: true,
		current: "Account",
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await userEvent.hover(panel.getByRole("button", { name: "Not connected" }));
		await expectSettledVisible(
			await screen.findByText("No member of this workspace has connected this account."),
		);
	},
});

export const LongNames = meta.story({
	args: {
		name: LONG_NAME,
		accounts: [
			{ provider: "GITHUB", name: "@annelise-katharina-von-hohenberg-schoenau" },
			{ provider: "GITLAB", name: "@akvhs", host: "gitlab.example.edu" },
			{ provider: "GITLAB", name: "@annelise.hohenberg", host: "code.research.example" },
			...["SLACK", "OUTLINE", "FIGMA"].flatMap((provider) =>
				["@annelise", "@a.hohenberg", "@akh"].map((name) => ({ provider, name })),
			),
		],
		places: [
			"course/ws26/teams/team-05-pier-planner",
			"ui-accessibility-and-internationalization",
			"tidewater",
			"tidewater-docs",
			"helm-charts",
			"#dev-core",
			"Engineering / Architecture",
		].map((name) => ({ name, link: <WorkLevelLink level={placeLevel(name)} /> })),
		placesLabel: "Repositories and channels",
		lastEvent: daysBefore(41),
		isYou: false,
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByRole("button", { name: "9 more accounts" })).toBeVisible();
		await expect(
			within(panel).getByRole("button", { name: "5 more repositories and channels" }),
		).toBeVisible();
		// The actions keep their place beside the path, however long the name is.
		const actions = within(panel).getByRole("link", { name: /Open in GitHub/u });
		const close = within(panel).getByRole("button", { name: "Close" });
		await expect(
			Math.abs(actions.getBoundingClientRect().top - close.getBoundingClientRect().top),
		).toBeLessThan(8);
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading person",
		);
		await expect(within(panel).queryByText("Ilse Brandvold")).toBeNull();
	},
});

/** On a phone each fact takes a line with its label, and the actions share one menu. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByText("Accounts")).toBeVisible();
		await expect(within(panel).getByText("Last activity")).toBeVisible();
		await userEvent.click(within(panel).getByRole("button", { name: "More actions" }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: "Open as page" }));
	},
});

export const PhoneLongNames = meta.story({
	...LongNames.input,
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});
