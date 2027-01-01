import { expect, fn } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkspaceAutomationAccountsSettings } from "./WorkspaceAutomationAccountsSettings";

const account = (id: string, login: string, provider = "GITHUB") => ({
	personKey: `member.${id}`,
	accountKey: `actor.${id}`,
	reference: exampleReference({ kind: "person", provider, id, nativeLabel: login, title: login }),
});
const ACCOUNTS = [account("11", "release-bot"), account("12", "lab-mirror", "GITLAB")];

const NO_MORE = { hasMore: false, isLoadingMore: false, isRefreshing: false, onLoadMore: fn() };
const ready = (accounts: ReturnType<typeof account>[]) => ({
	status: "ready" as const,
	accounts,
	...NO_MORE,
});

const meta = preview.meta({
	component: WorkspaceAutomationAccountsSettings,
	parameters: { docs: isolatedDocs, layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	args: { state: ready(ACCOUNTS), restoring: undefined, onCountAsPerson: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const [first] = canvas.getAllByRole("button", { name: /^Count as a person/u });
		if (!first) {
			throw new Error("No row offers to count an account as a person.");
		}
		await userEvent.click(first);
		await expect(args.onCountAsPerson).toHaveBeenCalledWith(ACCOUNTS[0]);
	},
});

export const Saving = meta.story({ args: { restoring: "actor.11" } });

export const Empty = meta.story({
	args: { state: ready([]) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("No accounts that you can open are counted as automation."),
		).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

/** A page with no account of an admin's mark does not say that there is none. */
export const ReadingOn = meta.story({
	args: { state: { ...ready([]), hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/No accounts that you can open/u)).not.toBeInTheDocument();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() } },
});

export const MoreToLoad = meta.story({ args: { state: { ...ready(ACCOUNTS), hasMore: true } } });

export const Phone = meta.story({
	args: {
		state: ready([account("13", "course-ws26-team-03-realtime-collaboration-release-bot")]),
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
