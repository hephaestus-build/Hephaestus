import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { issue } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { hoursBefore } from "@/stories/story-clock";
import { ScmContent, type ScmDetail } from "./ScmContent";

const work = {
	id: 41,
	reference: issue,
	type: "ISSUE",
	state: "OPEN",
	isDraft: false,
} satisfies ScmDetail["work"];
const meta = preview.meta({
	component: ScmContent,
	args: {
		detail: {
			work,
			labels: [],
			body: "I saved a route with two stops. Only the first stop appeared when I opened it again.",
		},
		level: 2,
		renderAuthor: ({ login }) => <bdi>{login}</bdi>,
		renderBranch: (name) => <code>{name}</code>,
		renderLabel: ({ name }) => <bdi>{name}</bdi>,
	},
});
export const DescriptionOnly = meta.story();
export const UntrustedText = meta.story({
	args: {
		level: 3,
		detail: {
			work,
			labels: [],
			body: '## Route preview\n\n![Map](https://example.invalid/map.png)\n\n<img src="https://example.invalid/pixel">\n\n[Open map](javascript:alert(1))',
		},
	},
	play: async ({ canvas, canvasElement }) => {
		const heading = await canvas.findByRole("heading", { name: "Route preview", level: 4 });
		await expect(heading.closest("[data-agent-hidden]")).not.toBeNull();
		await expect(canvasElement.querySelector("img")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
export const RestrictedDetails = meta.story({
	args: {
		detail: {
			work: {
				...work,
				author: { id: 5, login: "private", reference: { availability: "UNAVAILABLE" } },
				updatedAt: hoursBefore(2),
			},
			labels: [
				{
					id: 7,
					color: "abc123",
					reference: exampleReference({
						...issue.origin,
						id: "7",
						kind: "scm.label",
						title: "private",
						availability: "REMOVED",
					}),
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Updated/u)).toBeVisible();
		await expect(canvas.queryByText(/^Opened/u)).toBeNull();
		await expect(canvas.queryByText("private")).toBeNull();
	},
});
export const Empty = meta.story({
	args: { detail: { work, labels: [], body: "  " } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});

export const ChecksOnly = meta.story({
	args: {
		detail: { work: { ...work, type: "PULL_REQUEST" }, labels: [] },
		children: <p>Tests passed</p>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Tests passed").closest("[data-agent-hidden]")).not.toBeNull();
	},
});

export const IssueWithChangeData = meta.story({
	args: {
		detail: {
			work,
			labels: [],
			changes: { baseSha: "17bcf914", headSha: "d8be241", partial: true, files: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("region", { name: "Files changed" })).toBeNull();
		await expect(canvas.queryByText("17bcf914")).toBeNull();
	},
});

export const FeedbackOnly = meta.story({
	args: { detail: { work, labels: [] }, afterSummary: <h2>Practice feedback</h2> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Practice feedback" })).toBeVisible();
	},
});
