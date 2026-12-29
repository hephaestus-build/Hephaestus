import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ITEM_KIND } from "@/lib/item-kinds";
import { expectNoPageOverflow } from "@/stories/reflow";
import { WorkIdentity } from "./WorkIdentity";

const meta = preview.meta({
	component: WorkIdentity,
	args: { item: { kind: ITEM_KIND.pullRequest, label: "#232", provider: "GITHUB" } },
});
export const PullRequest = meta.story({});
export const MergeRequest = meta.story({
	args: { item: { kind: ITEM_KIND.pullRequest, label: "!232", provider: "GITLAB" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitLab")).toBeVisible();
		await expect(canvas.getByText("Merge request !232")).toBeVisible();
	},
});
export const DifferentSources = meta.story({
	render: (args) => (
		<ul className="space-y-3 text-sm">
			<li>
				<WorkIdentity {...args} />
			</li>
			<li>
				<WorkIdentity item={{ kind: ITEM_KIND.issue, label: "#22", provider: "GITLAB" }} />
			</li>
			<li>
				<WorkIdentity item={{ kind: ITEM_KIND.thread, label: "Design team", provider: "SLACK" }} />
			</li>
			<li>
				<WorkIdentity
					item={{ kind: ITEM_KIND.document, label: "Release plan", provider: "OUTLINE" }}
				/>
			</li>
			<li>
				<WorkIdentity item={{ kind: ITEM_KIND.board, label: "Sign up", provider: "FIGMA" }} />
			</li>
		</ul>
	),
});
export const UnknownProvider = meta.story({
	args: { item: { kind: "design.prototype", label: "Prototype", provider: "NEW_PROVIDER" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Other provider")).toBeVisible();
		await expect(canvas.getByText("Other work")).toBeVisible();
	},
});
export const WithoutProvider = meta.story({
	args: { item: { kind: ITEM_KIND.pullRequest, label: "#12" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pull or merge request #12")).toBeVisible();
		await expect(canvas.queryByText("GitHub")).toBeNull();
	},
});
export const LongPath = meta.story({
	args: {
		item: {
			kind: ITEM_KIND.file,
			label: "core/client/delivery/queue/RetryTimeoutSpecification.ts",
			provider: "GITHUB",
		},
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
