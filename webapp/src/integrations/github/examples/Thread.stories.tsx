import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubDiff, GitHubReviewThread } from "@/integrations/github/components/Diff";
import { State } from "@/integrations/github/components/State";
import { conversation } from "@/integrations/github/components/states";
import * as f from "@/integrations/github/foundations/fixtures";
import { summaryControls } from "@/stories/change-source-input";

const threadExample = (r: Register) => (
	<GitHubDiff diff={{ ...f.diff, viewed: false, thread: f.thread }} register={r} />
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the conversation at the exact line under review. */
export const Default = meta.story({
	render: () => threadExample("native"),
	play: async ({ canvas }) => {
		const suggestion = canvas.getByText("Suggested change");
		const context = canvas.getByText(/return departuresFor/u);
		await expect(canvas.getByText("New line 42")).toBeVisible();
		await expect(suggestion.compareDocumentPosition(context)).toBe(
			Node.DOCUMENT_POSITION_FOLLOWING,
		);
	},
});
export const Summary = meta.story({ render: () => <GitHubReviewThread thread={f.thread} /> });
export const OriginalLine = meta.story({
	render: () => (
		<GitHubDiff
			diff={{
				...f.diff,
				thread: {
					location: f.diff.location,
					anchor: { side: "OLD", line: 42 },
					comments: [
						{
							author: f.reviewer,
							when: "6 hours ago",
							body: "Calendar days lose the 00:20 departure.",
						},
					],
				},
			}}
		/>
	),
});
export const Suggestion = meta.story({ render: () => <GitHubReviewThread thread={f.thread} /> });
export const Applied = meta.story({ render: () => <GitHubDiff diff={f.corrected} /> });
export const Outdated = meta.story({
	render: () => <GitHubReviewThread thread={{ ...f.thread, outdated: true }} />,
});
export const Resolved = meta.story({
	render: () => <GitHubReviewThread thread={f.resolved} />,
	play: async ({ canvas, userEvent }) => {
		const comment = canvas.getByText(/The first boat leaves/u);
		await expect(comment).not.toBeVisible();
		await expect(canvas.getByText("Applied")).toBeVisible();
		const summary = summaryControls(userEvent, canvas.getByText("Resolved"));
		await summary.click();
		await expect(comment).toBeVisible();
		await summary.pressEnter();
		await expect(comment).not.toBeVisible();
	},
});
export const States = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={conversation.UNRESOLVED} />
			<State state={conversation.RESOLVED} />
			<State state={conversation.OUTDATED} />
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => threadExample("compact"),
});
