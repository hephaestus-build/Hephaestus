import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { expect } from "storybook/test";
import { lists, waiting } from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { GitLabIssueBoard } from "./IssueBoard";

// Compare three lists of work in the same project.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-228" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-228" register="compact" />,
});

export const EmptyLane = meta.story({
	render: () => (
		<GitLabIssueBoard
			path={["Harbor", "Catalog", "Issue boards", "Search"]}
			lists={[...lists.slice(0, 2), { title: waiting, items: [] }, ...lists.slice(2)]}
			register="native"
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("region", { name: "Issue lists" })).toHaveFocus();
		await expect(canvas.getByText("No issues")).toBeVisible();
		await expectNoPageOverflow();
	},
});
