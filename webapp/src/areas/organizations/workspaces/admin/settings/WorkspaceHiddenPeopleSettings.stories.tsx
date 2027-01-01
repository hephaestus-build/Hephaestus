import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkspaceHiddenPeopleSettings } from "./WorkspaceHiddenPeopleSettings";

const person = (id: string, login: string, title: string, provider = "GITHUB") => ({
	key: `${provider.toLowerCase()}.account.${id}`,
	accounts: [
		{
			key: `${provider.toLowerCase()}.account.${id}`,
			automated: false,
			reference: exampleReference({
				kind: "person",
				provider,
				id,
				nativeLabel: login,
				title,
			}),
		},
	],
});
const ADA = person("11", "ada", "Ada Lovelace");
const BOB = person("12", "bob", "Bob Brenner");

const NO_MORE = { hasMore: false, isLoadingMore: false, isRefreshing: false, onLoadMore: fn() };
const ready = (people: ReturnType<typeof person>[]) => ({
	status: "ready" as const,
	people,
	...NO_MORE,
});

const meta = preview.meta({
	component: WorkspaceHiddenPeopleSettings,
	parameters: { docs: isolatedDocs, layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "ase",
		state: ready([ADA, BOB]),
		restoring: undefined,
		onShowAgain: fn(),
	},
});

/**
 * A person an admin hid with no membership is shown again here. Members and teams are shown again
 * on their own pages, which the section names and links.
 */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const section = within(canvas.getByRole("region", { name: "Hidden people" }));
		await expect(section.getAllByRole("listitem")).toHaveLength(2);
		const name = document.createRange();
		name.selectNodeContents(section.getByText("Ada Lovelace"));
		await expect(name.getClientRects()).toHaveLength(1);
		await expect(section.getByRole("link", { name: "Members" })).toHaveAttribute(
			"href",
			"/w/ase/admin/members",
		);
		await expect(section.getByRole("link", { name: "People" })).toHaveAttribute(
			"href",
			"/w/ase/people",
		);
		const [ada] = section.getAllByRole("button", { name: /^Show again/u });
		await userEvent.click(ada ?? section.getByRole("list"));
		await expect(args.onShowAgain).toHaveBeenCalledWith("github.account.11");
	},
});

/** The section stays where the hide dialog sends an admin, and says that nobody is in it. */
export const NobodyHidden = meta.story({
	args: { state: ready([]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Hidden people" })).toBeVisible();
		await expect(canvas.getByText("No hidden nonmembers.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Show again/u })).toBeNull();
	},
});

export const ShowingAgain = meta.story({
	args: { state: ready([ADA]), restoring: ADA.key },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /^Show again/u })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** While the hidden people are read, nothing claims nobody is hidden. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Hidden people" })).toBeVisible();
		await expect(canvas.queryByText("No hidden nonmembers.")).toBeNull();
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load hidden people")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(
			args.state.status === "error" ? args.state.onRetry : undefined,
		).toHaveBeenCalledOnce();
	},
});

/** A refused read shows nobody and no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You do not have access to hidden people")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /^Show again/u })).toBeNull();
	},
});

/** A failed refresh keeps the people last read, and their Show again, with a notice and Retry. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready([ADA]),
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hidden people may be out of date")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Retry/u })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: /^Show again/u })).toBeEnabled();
	},
});

export const Retrying = meta.story({
	args: {
		state: {
			...ready([ADA]),
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByText("Ada Lovelace")).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const UnavailablePerson = meta.story({
	args: {
		state: {
			...ready([]),
			people: [
				{
					key: ADA.key,
					accounts: ADA.accounts.map((account) => ({
						...account,
						reference: { ...account.reference, availability: "UNAVAILABLE" },
					})),
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /^Show again/u })).toBeNull();
		await expect(canvas.queryByText("Ada Lovelace")).toBeNull();
	},
});

/** One person with accounts in two tools has a row for each, and each row names its tool. */
export const TwoAccountsOfOnePerson = meta.story({
	args: { state: ready([ADA, person("11", "ada", "Ada Lovelace", "GITLAB")]) },
	play: async ({ canvas }) => {
		const [onGitHub, onGitLab] = canvas.getAllByRole("listitem");
		await expect(onGitHub).toHaveTextContent("GitHub");
		await expect(onGitLab).toHaveTextContent("GitLab");
	},
});

export const MoreToLoad = meta.story({
	args: { state: { ...ready([ADA]), hasMore: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /more hidden people/u })).toBeVisible();
	},
});
