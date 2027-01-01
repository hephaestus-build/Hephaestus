import {
	CommentIcon,
	GitBranchIcon,
	FileCodeIcon,
	GitPullRequestIcon,
	IssueOpenedIcon,
} from "@primer/octicons-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { adapter } from "@/integrations/github/artwork";
import { Icons, KindIcons } from "./Icons";

/** Find the Octicon for a kind of work, an event or a state. */
const meta = preview.meta({ component: Icons, parameters: { layout: "padded" } });
export const Catalogue = meta.story({ render: () => <Icons /> });
export const Search = meta.story({
	render: () => <Icons />,
	play: async ({ canvas, userEvent }) => {
		const input = canvas.getByRole("searchbox", { name: "Find an Octicon" });
		await userEvent.type(input, "merge queue");
		canvas.getByText("GitMergeQueueIcon");
		await expect(canvas.queryByText("FileCodeIcon")).toBeNull();
		await userEvent.type(input, "xxxx");
		await expect(canvas.getByText("No matching icons")).toBeVisible();
		await userEvent.clear(input);
		canvas.getByText("FileCodeIcon");
	},
});
export const UnknownState = meta.story({
	render: () => <KindIcons />,
	play: async () => {
		await expect(adapter.kind("github.pull_request")).toBe(GitPullRequestIcon);
		await expect(adapter.kind("github.issue")).toBe(IssueOpenedIcon);
		await expect(adapter.kind("scm.snippet")).toBe(FileCodeIcon);
		await expect(adapter.kind("branch")).toBe(GitBranchIcon);
		await expect(adapter.state("scm.comment", "EDITED")?.icon).toBe(CommentIcon);
		await expect(adapter.state("github.issue", "DUPLICATE")?.label).toBe("Closed as a duplicate");
		await expect(adapter.state("github.pull_request", "DUPLICATE")).toBeUndefined();
		await expect(adapter.kind("unknown")).toBeUndefined();
		await expect(adapter.state("github.issue", "UNKNOWN")).toBeUndefined();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Icons />,
});
