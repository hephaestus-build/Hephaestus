import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";

import { InstallActionSkeleton } from "./CreateWorkspaceSkeletons";

/**
 * What the GitHub setup page shows while the provider options are read: the outline of what
 * replaces it, not a spinner in a fixed box, so the page does not jump on arrival. It shows nothing
 * for the first second, so a quick read flashes nothing.
 */
const meta = preview.meta({
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<PageLayout width="reading">
				<Story />
			</PageLayout>
		),
	],
});

/** Past the one second it waits for. */
const SHOWN = { timeout: 3000 };

/** The instructions and install button on the GitHub page. */
export const InstallAction = meta.story({
	render: () => <InstallActionSkeleton />,
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("Loading the GitHub App link…", undefined, SHOWN),
		).toBeVisible();
	},
});
