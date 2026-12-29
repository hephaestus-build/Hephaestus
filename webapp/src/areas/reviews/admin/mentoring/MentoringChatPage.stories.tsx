import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";

import { rows, usage, noUsage } from "./mentoring-fixtures";
import { MentoringChatPage } from "./MentoringChatPage";
import { MentoringRuns } from "./MentoringRuns";

const ready = (value: string) => ({ status: "ready" as const, value });
const modelLink = <InlineLink href="#models">AI models</InlineLink>;
const meta = preview.meta({
	component: MentoringChatPage,
	decorators: [withStandardPage],
	parameters: {
		layout: "fullscreen",
		router: { initialUrl: "/w/demo/admin/mentoring-conversations" },
		chromatic: { viewports: [390, 1440] },
	},
	tags: ["page"],
	args: {
		workspaceSlug: "demo",
		runs: (
			<MentoringRuns
				usage={usage}
				workspaceSlug="orbit"
				filters={{ range: "30d" }}
				onChange={fn()}
				state={{
					status: "ready",
					rows,
					total: rows.length,
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: fn(),
				}}
			/>
		),
		access: { state: ready("People who chose cloud AI"), link: modelLink },
		where: {
			state: ready("In the app. Slack refused the connection."),
			link: <InlineLink href="#slack">Slack integration</InlineLink>,
		},
		sources: {
			state: ready("2 repositories, 0 channels, 0 collections"),
			link: <InlineLink href="#integrations">Integrations</InlineLink>,
		},
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Slack integration" })).toBeVisible();
		await expect(canvas.getByText("People who chose cloud AI")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: {
		runs: (
			<MentoringRuns
				usage={noUsage}
				workspaceSlug="orbit"
				filters={{ range: "30d" }}
				onChange={fn()}
				state={{
					status: "ready",
					rows: [],
					total: 0,
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: fn(),
				}}
			/>
		),
	},
});
export const NoModel = meta.story({
	args: {
		access: { state: ready("Nobody yet. There is no model ready for chat."), link: modelLink },
	},
});

export const Loading = meta.story({
	args: {
		access: { state: { status: "loading" }, link: modelLink },
	},
});

export const ErrorState = meta.story({
	args: {
		access: {
			state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
			link: modelLink,
		},
	},
});
