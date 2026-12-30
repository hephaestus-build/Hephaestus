import type { ReactNode } from "react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Button } from "@/components/ui/button";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";

import { LevelBody } from "./LevelBody";
import { LevelEmpty, LevelError, LevelLoading, LevelNotAvailable } from "./LevelStates";

const noop = () => undefined;

/** One level over a page, with the body that a story gives. */
function PlaceLevelExample({ children }: { children: ReactNode }) {
	return (
		<InLevelStack
			entry={{ kind: "place", id: "github:tidewater-project/tidewater" }}
			path={{ behind: [{ label: "Work", depth: 0 }], onClose: noop }}
		>
			{(level) => (
				<>
					<LevelHeader
						{...level}
						current="Repository"
						title="tidewater"
						description="Repository in tidewater-project · 12 people · 9 open"
					/>
					{children}
				</>
			)}
		</InLevelStack>
	);
}

const onRetry = fn();
const onClear = fn();

const meta = preview.meta({
	component: LevelLoading,
	subcomponents: { LevelEmpty, LevelError, LevelNotAvailable },
	tags: ["drawer-level"],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [
		(Story) => (
			<PlaceLevelExample>
				<LevelBody>
					<Story />
				</LevelBody>
			</PlaceLevelExample>
		),
		withPageBehind,
	],
	args: { label: "Loading api…" },
});

/** The shape of the first block and of the list, announced once. */
export const Loading = meta.story({
	play: async () => {
		const level = await settledDrawerPanel();
		await waitFor(async () =>
			expect(within(level).getByRole("status")).toHaveTextContent("Loading api…"),
		);
	},
});

/** The caller knows how many rows come, so the level does not jump when they arrive. */
export const LoadingTwelveRows = meta.story({ args: { rows: 12 } });

export const Empty = meta.story({
	render: () => (
		<LevelEmpty
			title="No work here this week"
			description="Work appears here after somebody opens, reviews or merges something in api."
		/>
	),
});

export const EmptyWithAction = meta.story({
	render: () => (
		<LevelEmpty
			title="No work matches your filters"
			action={
				<Button variant="outline" onClick={onClear}>
					Clear filters
				</Button>
			}
		/>
	),
	play: async ({ userEvent }) => {
		const level = within(await settledDrawerPanel());
		await userEvent.click(level.getByRole("button", { name: "Clear filters" }));
		await expect(onClear).toHaveBeenCalledOnce();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	render: () => (
		<LevelError what="the work in api" error={{ status: 503 }} pending={false} onRetry={onRetry} />
	),
	play: async ({ userEvent }) => {
		const level = within(await settledDrawerPanel());
		await expect(level.getByText("Couldn’t load the work in api")).toBeVisible();
		await userEvent.click(level.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

/** The address names something that is gone: the title says so, and Retry is not offered. */
export const ErrorNotFound = meta.story({
	render: () => (
		<LevelError
			what="this pull request"
			error={{ status: 404 }}
			pending={false}
			onRetry={onRetry}
		/>
	),
	play: async () => {
		const level = within(await settledDrawerPanel());
		await expect(level.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
	},
});

/** The thing exists. The reader's account in the tool cannot open it. */
export const NotAvailable = meta.story({
	render: () => (
		<LevelNotAvailable
			what="pull request"
			toolName="GitHub"
			href="https://github.com/atlas/api/pull/231"
		/>
	),
	play: async () => {
		const level = within(await settledDrawerPanel());
		await expect(
			level.getByText("This pull request exists, but you can’t open it in GitHub."),
		).toBeVisible();
		await expect(level.getByRole("link", { name: /^Go to GitHub/u })).toHaveAttribute(
			"href",
			"https://github.com/atlas/api/pull/231",
		);
	},
});

/** Slack gives no address for a channel that the reader is not in. */
export const NotAvailableWithoutAddress = meta.story({
	render: () => <LevelNotAvailable what="channel" toolName="Slack" />,
	play: async () => {
		const level = within(await settledDrawerPanel());
		await expect(level.getByText("Channel unavailable")).toBeVisible();
		await expect(level.queryByRole("link", { name: /Slack/u })).not.toBeInTheDocument();
	},
});

/** The address holds a key that names no record of a tool. Whether the thing exists is not known. */
export const NotAvailableWithoutTool = meta.story({
	render: () => <LevelNotAvailable what="person" />,
	play: async () => {
		const level = within(await settledDrawerPanel());
		await expect(level.getByText("Person unavailable")).toBeVisible();
		await expect(level.queryByText(/exists/u)).not.toBeInTheDocument();
		await expect(level.queryByRole("link", { name: /^Go to/u })).not.toBeInTheDocument();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	parameters: { chromatic: { viewports: [390] } },
	render: () => (
		<LevelNotAvailable
			what="merge request"
			toolName="GitLab"
			href="https://gitlab.atlas.example/atlas/platform/routing/planner/-/merge_requests/18"
		/>
	),
});
