import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { DetailDrawerStack } from "@/components/layout/detail-drawer/DetailDrawerStack";
import { Button } from "@/components/ui/button";
import { ada, OVERVIEW, readyOverview, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind, withProvider } from "@/stories/decorators";
import { expectDismissed, expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { personLevel } from "./activity-search";
import { ActivityTiles } from "./ActivityTiles";
import { HidePersonAction } from "./HidePersonAction";
import { PersonActivityLevel } from "./PersonActivityLevel";
import { memberRepositoryState } from "./PersonActivitySections";

// The level has no page of its own, so every story mounts a real drawer over a real page.
const meta = preview.meta({
	component: PersonActivityLevel,
	parameters: { layout: "fullscreen" },
	decorators: [withPageBehind],
	// The level slides in; the accessibility check reads it only once it has landed.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
	args: {
		path: { behind: [{ label: "Workspace activity", depth: 0 }], onClose: fn() },
		login: ada.login,
		user: ada,
		providerType: "GITHUB",
		period: { kind: "preset", preset: "90d" },
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} providerType="GITHUB" />,
		repositories: memberRepositoryState(readyOverview(OVERVIEW)),
		workLog: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			onCopy: fn(async () => {
				/* the copy is the route's */
			}),
		},
	},
	argTypes: { path: { control: false } },
	tags: ["autodocs"],
	render: (args) => (
		<Stateful initial={[personLevel(ada.login)]}>
			{(stack, setStack) => (
				<DetailDrawerStack stack={stack} onClose={(depth) => setStack(stack.slice(0, depth))}>
					{(_entry, level) => (
						<PersonActivityLevel
							{...args}
							nested={level.nested}
							path={{
								behind: args.path.behind,
								onClose: (depth) => setStack(stack.slice(0, depth)),
							}}
						/>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Ada Lovelace" })).toBeVisible();
		await expect(panel.getByRole("link", { name: /ada on GitHub/u })).toHaveAttribute(
			"href",
			"https://github.com/ada",
		);
		// The same parts as the Activity page, after what needs you.
		const sections = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(sections).toStrictEqual(["Last 90 days", "Repositories", "Timeline"]);
		// A tile stacks its category over this person, which makes it this person's.
		await expect(panel.getByRole("link", { name: /^Reviews/u })).toHaveAttribute(
			"href",
			expect.stringContaining("detail=activity:reviews"),
		);
	},
});

export const BeforeThePeopleArrive = meta.story({
	args: { user: undefined },
	play: async () => {
		// The login stands in for the name until the people list names them.
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "ada" })).toBeVisible();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const Loading = meta.story({
	args: {
		summary: <ActivityTiles state={{ status: "loading" }} providerType="GITHUB" />,
		repositories: undefined,
		workLog: { status: "loading" },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("link", { name: /^Reviews/u })).not.toBeInTheDocument();
		await expect(panel.queryByRole("table", { name: "Repositories" })).not.toBeInTheDocument();
	},
});

export const UpdatingRepositories = meta.story({
	args: {
		summary: (
			<ActivityTiles
				state={{ status: "ready", overview: OVERVIEW, stale: true }}
				providerType="GITHUB"
			/>
		),
		repositories: memberRepositoryState({ status: "ready", overview: OVERVIEW, stale: true }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const region = panel.getByRole("region", { name: "Repositories" });
		await expect(region).toHaveAttribute("aria-busy", "true");
		await expect(within(region).getByRole("table", { name: "Repositories" })).toBeVisible();
		const cue = within(region).getByText("Updating repository counts…");
		await expect(cue).toBeVisible();
		await expect(cue.getBoundingClientRect().width).toBeGreaterThan(1);
		await expect(cue.getBoundingClientRect().height).toBeGreaterThan(1);
	},
});

/** Nobody by this login contributed in the period, which the level says instead of zeros. */
export const Absent = meta.story({
	args: { user: undefined, absent: true },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No activity in this range")).toBeVisible();
		await expect(panel.queryByRole("heading", { name: "Timeline" })).not.toBeInTheDocument();
	},
});

const retry = fn();

export const Failed = meta.story({
	args: {
		summary: (
			<ActivityTiles
				state={{ status: "error", error: new Error("Network down"), onRetry: retry }}
				providerType="GITHUB"
			/>
		),
		repositories: undefined,
		workLog: { status: "error", error: new Error("Network down"), onRetry: retry },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getAllByRole("alert")).toHaveLength(2);
		await expect(panel.queryByRole("table", { name: "Repositories" })).not.toBeInTheDocument();
	},
});

/** A workspace admin sees how the account counts, in the level's footer. */
export const WithAutomationAction = meta.story({
	args: {
		automationAction: (
			<Button variant="outline" size="sm">
				Treat as automation
			</Button>
		),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Treat as automation" })).toBeVisible();
	},
});

export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} providerType="GITLAB" />,
	},
});

export const GitLabDark = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} providerType="GITLAB" />,
	},
	globals: { theme: "dark" },
});

export const Dark = meta.story({ globals: { theme: "dark" } });

const hide = fn();

/** An admin who may count the account and leave the person out sees both, in the level's footer. */
export const WithAdminActions = meta.story({
	args: {
		automationAction: (
			<Button variant="outline" size="sm">
				Treat as automation
			</Button>
		),
		hideAction: <HidePersonAction name="Ada Lovelace" pending={false} onConfirm={hide} />,
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Treat as automation" })).toBeVisible();
		const hideButton = panel.getByRole("button", { name: "Hide from activity" });
		await expect(hideButton).toBeVisible();
		// The question opens over the level; Cancel closes only the question, not the person's level.
		await userEvent.click(hideButton);
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByRole("heading", { name: "Hide Ada Lovelace from activity?" }),
		).toBeVisible();
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expectDismissed("alertdialog");
		await expect(hide).not.toHaveBeenCalled();
		await expect(panel.getByRole("heading", { name: "Ada Lovelace" })).toBeVisible();
		await expect(hideButton).toHaveFocus();
	},
});

/** Provider data may have no display name or profile link; neither is fabricated. */
export const LoginOnly = meta.story({
	args: { user: { login: ada.login, name: "", avatarUrl: "", htmlUrl: "" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: /^ada$/u })).toBeVisible();
		await expect(panel.getByText("ada on GitHub", { exact: true })).toBeVisible();
		await expect(panel.queryByRole("link", { name: /ada on GitHub/u })).not.toBeInTheDocument();
	},
});
