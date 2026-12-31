import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { GitLabGroup } from "@/api/types.gen";
import { AlertRegion } from "@/components/ui/alert";

import { makeGroup, withWizardReducer, withWizardState } from "@/stories/workspace-wizard";
import type { PagedChoices } from "./PagedChoiceList";
import { NoGroupsFound, SelectGroupStep } from "./SelectGroupStep";

const hephaestusGroup = makeGroup(1, "Hephaestus", "ls1intum/hephaestus", {
	visibility: "public",
});

const sampleGroups = [
	hephaestusGroup,
	makeGroup(2, "Artemis", "ls1intum/artemis", { visibility: "internal" }),
	makeGroup(3, "Athena", "ls1intum/athena"),
	makeGroup(4, "IRIS", "ls1intum/iris", { visibility: "public" }),
	makeGroup(5, "Design System", "ls1intum/design-system"),
];

const onlyPage = (items: GitLabGroup[]): PagedChoices<GitLabGroup> => ({
	status: "ready",
	items,
	page: 1,
	hasNextPage: false,
	search: "",
});

/**
 * Group picker step in the GitLab workspace creation wizard.
 * GitLab searches and pages the list. The step shows one page as radios, with avatars and
 * visibility badges, and names the chosen group on every page.
 */
const meta = preview.meta({
	component: SelectGroupStep,
	args: {
		choices: onlyPage(sampleGroups),
		onSearch: fn(),
		onPreviousPage: fn(),
		onNextPage: fn(),
	},
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Radio-group list of GitLab groups, one page at a time. The route reads the pages; WizardContext holds the choice.",
			},
		},
	},
	decorators: [
		withWizardReducer({ step: 2 }),
		(Story) => (
			<div className="w-96 max-w-full">
				<Story />
			</div>
		),
	],
});

/** One page with every group and none chosen. A press chooses a group and names it above the list. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Choose a group.")).toBeVisible();
		await expect(canvas.queryByRole("navigation", { name: "Group pages" })).toBeNull();
		await userEvent.click(canvas.getByRole("radio", { name: /Artemis/u }));
		await expect(canvas.getByRole("radio", { name: /Artemis/u })).toBeChecked();
		await expect(canvas.getByText("Selected:")).toHaveTextContent(
			"Selected: GitLab ls1intum/artemis",
		);
	},
});

/** A chosen group on the page shown. */
export const WithSelection = meta.story({
	decorators: [withWizardState({ step: 2, selectedGroup: hephaestusGroup })],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: /Hephaestus/u })).toBeChecked();
	},
});

/** The second page of a long list. Both directions stay open. */
export const SecondPage = meta.story({
	args: {
		choices: {
			status: "ready",
			items: [makeGroup(101, "Group 101", "org/group-101")],
			page: 2,
			hasNextPage: true,
			search: "",
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Page 2")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Next page" }));
		await expect(args.onNextPage).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Previous page" }));
		await expect(args.onPreviousPage).toHaveBeenCalledOnce();
	},
});

/**
 * The chosen group is on another page: no radio is checked here, the line above the list still
 * names the choice, and Tab still reaches the first radio.
 */
export const ChosenOnAnotherPage = meta.story({
	args: {
		choices: {
			status: "ready",
			items: [
				makeGroup(101, "Group 101", "org/group-101"),
				makeGroup(102, "Group 102", "org/g-102"),
			],
			page: 2,
			hasNextPage: false,
			search: "",
		},
	},
	decorators: [withWizardState({ step: 2, selectedGroup: hephaestusGroup })],
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Selected:")).toHaveTextContent(
			"Selected: GitLab ls1intum/hephaestus",
		);
		for (const radio of canvas.getAllByRole("radio")) {
			await expect(radio).not.toBeChecked();
		}
		await userEvent.click(canvas.getByRole("button", { name: "Search" }));
		await userEvent.tab();
		await expect(canvas.getByRole("radio", { name: /Group 101/u })).toHaveFocus();
	},
});

/** The search goes to GitLab when it is sent, without the spaces around it. Clear only empties the draft. */
export const Search = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Search groups" });
		await userEvent.type(search, " iris {Enter}");
		await expect(args.onSearch).toHaveBeenCalledOnce();
		await expect(args.onSearch).toHaveBeenCalledWith("iris");

		await userEvent.click(canvas.getByRole("button", { name: "Clear search" }));
		await expect(search).toHaveValue("");
		await expect(search).toHaveFocus();
		await expect(args.onSearch).toHaveBeenCalledOnce();
	},
});

/** GitLab finds no group for the search. This says nothing about the token. */
export const SearchMatchesNothing = meta.story({
	args: {
		choices: { status: "ready", items: [], page: 1, hasNextPage: false, search: "zzz" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("searchbox", { name: "Search groups" })).toHaveValue("zzz");
		await expect(canvas.getByText("No matching groups.")).toBeVisible();
		await expect(canvas.queryByText(/No groups found/u)).toBeNull();
	},
});

/** This page of the search is empty, and other pages can still hold a match. */
export const SearchPageWithoutMatches = meta.story({
	args: {
		choices: { status: "ready", items: [], page: 1, hasNextPage: true, search: "zzz" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No matching groups on this page.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Next page" })).toBeEnabled();
	},
});

/** A page is on its way. */
export const Loading = meta.story({
	args: { choices: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading groups…")).toBeVisible();
		await expect(canvas.queryByRole("radio")).toBeNull();
	},
});

/** GitLab limits requests: the text names the wait, and a retry reads the same page again. */
export const GitLabLimitsRequests = meta.story({
	args: {
		choices: {
			status: "error",
			pending: false,
			error: {
				status: 503,
				detail: "GitLab limits requests at the moment. Try again in 2 minutes.",
			},
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/Couldn’t load your groups.*Try again in 2 minutes/u,
		);
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/**
 * The token reads no groups: the wizard shows this message in place of the step, in a live region
 * that was mounted before (the route test checks that order).
 */
export const NoGroups = meta.story({
	render: () => (
		<AlertRegion>
			<NoGroupsFound />
		</AlertRegion>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(/No groups found/u);
	},
});

const VISIBILITIES = ["public", "internal", "private"];

/** A full page scrolls in its own box. */
export const ManyGroups = meta.story({
	args: {
		choices: {
			status: "ready",
			items: Array.from({ length: 30 }, (_, i) =>
				makeGroup(i + 100, `Group ${i + 1}`, `org/group-${i + 1}`, {
					visibility: VISIBILITIES[i % 3],
				}),
			),
			page: 1,
			hasNextPage: true,
			search: "",
		},
	},
});

/** Groups without an avatar show their initials. */
export const NoAvatars = meta.story({
	args: { choices: onlyPage(sampleGroups.map((group) => ({ ...group, avatarUrl: undefined }))) },
});
