import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	GitLabWizardSkeleton,
	InstallActionSkeleton,
	ProviderChoiceSkeleton,
} from "./CreateWorkspaceSkeletons";

/**
 * What the workspace creation pages show while the provider options are read. Each is the outline
 * of what replaces it, not a spinner in a fixed box, so the page does not jump on arrival. They
 * show nothing for the first second, so a quick read flashes nothing.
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

/** Past the one second they wait for. */
const SHOWN = { timeout: 3000 };

/** The two provider cards, in the grid that the real cards take. */
export const ProviderChoice = meta.story({
	render: () => <ProviderChoiceSkeleton />,
	play: async ({ canvas }) => {
		// A read that answers within a second shows no stand-in at all.
		await expect(canvas.queryByText("Loading the providers…")).toBeNull();
		await expect(await canvas.findByText("Loading the providers…", undefined, SHOWN)).toBeVisible();
	},
});

/** The instructions and install button on the GitHub page. */
export const InstallAction = meta.story({
	render: () => <InstallActionSkeleton />,
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("Loading the GitHub App link…", undefined, SHOWN),
		).toBeVisible();
	},
});

/** The GitLab wizard's first step: description, progress, instance and token fields. */
export const GitLabWizard = meta.story({
	render: () => <GitLabWizardSkeleton />,
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("Loading the GitLab setup…", undefined, SHOWN),
		).toBeVisible();
	},
});

export const GitLabWizardDark = meta.story({
	...GitLabWizard.input,
	globals: { theme: "dark" },
});

/** In a 320 px window no outline pushes the page wider than the window. */
export const GitLabWizardOnAPhone = meta.story({
	...GitLabWizard.input,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading the GitLab setup…", undefined, SHOWN);
		await expectNoPageOverflow();
	},
});
