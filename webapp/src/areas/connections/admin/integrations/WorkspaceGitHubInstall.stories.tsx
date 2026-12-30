import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { WorkspaceGitHubInstall } from "./WorkspaceGitHubInstall";

const meta = preview.meta({
	component: WorkspaceGitHubInstall,
	args: { workspaceSlug: "harbor", onInstall: fn(), pending: false },
	decorators: [
		(Story) => (
			<PageLayout width="reading">
				<PageHeader title="Connect GitHub" />
				<Story />
			</PageLayout>
		),
	],
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("harbor")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Continue to GitHub" }));
		await expect(args.onInstall).toHaveBeenCalledOnce();
	},
});

export const Opening = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Opening GitHub…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
