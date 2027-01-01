import { expect, spyOn } from "storybook/test";
import preview from "#.storybook/preview";

import type { EvidenceCitation } from "@/api/types.gen";
import { gitlabMergeRequest } from "@/areas/reviews/runs/trace/fixtures";
import { EvidenceOrigin } from "@/areas/reviews/vocabulary/evidence-origin";
import { knownEvidenceSourceKinds } from "@/domain/evidence/evidence-source-defs";
import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckEvidence } from "./CheckEvidence";

const CITATION_BY_KIND: Record<string, { path: string; quote: string }> = {
	"design.content": {
		path: "Checkout flow",
		quote: "Pay now. You can cancel until the order ships.",
	},
	"design.work.elements": {
		path: "Retro board",
		quote: "Ship smaller changes, so that a review takes minutes.",
	},
	"design.file.metadata": {
		path: "Checkout redesign",
		quote: "Version 214, saved on 4 May 2026 at 10:12.",
	},
	"design.file.pages": {
		path: "Mobile",
		quote: "Cart, Address, Payment, Confirmation",
	},
	"design.file.frame": {
		path: "Payment",
		quote: "Card number, Expiry date, Security code",
	},
	"design.file.image": {
		path: "Payment",
		quote: "The button to pay is below the visible part of the screen.",
	},
	"design.file.comments": {
		path: "Comment by @grace",
		quote: "The error message should say which field is wrong.",
	},
	"design.file.versions": {
		path: "Version 213",
		quote: "Saved by Ada on 3 May 2026 at 16:40.",
	},
	"scm.pull-request.core": {
		path: "Pull request description",
		quote: "Adds the admin read surface for review output. Follow-up to #1402.",
	},
	"scm.pull-request.checks": {
		path: "Checks for the reviewed commit",
		quote: '"name": "build", "state": "success", "finished": true',
	},
	"scm.pull-request.diff": {
		path: "webapp/src/areas/reviews/runs/admin/ReviewRow.tsx",
		quote:
			'const routeName = "detection-output";\nreturn <Link to={routeName}>{entry.title}</Link>;',
	},
	"scm.pull-request.comments": {
		path: "Comment by @grace",
		quote: "Can we name this after what an operator is looking for rather than the pipeline stage?",
	},
	"scm.repository.tree": {
		path: "webapp/src/domain/items/item-kinds.ts",
		quote: 'export const ITEM_KIND = {\n\tpullRequest: "github.pull_request",\n};',
	},
	"scm.issue.core": {
		path: "Issue #1430",
		quote: "Operators cannot tell which reviews produced feedback and which were withheld.",
	},
	"scm.issue.comments": {
		path: "Comment by @ada",
		quote: "The wording here still uses the pipeline term — we agreed on checks.",
	},
	"docs.document.core": {
		path: "Reviewing practices",
		quote: "Feedback is addressed to the author, in the second person, and names one change.",
	},
	"docs.document.comments": {
		path: "Comment by @ada",
		quote: "The next paragraph explains how the limit protects the queue.",
	},
	"docs.document.revisions": {
		path: "Version 12",
		quote: "Saved on 4 May 2026 at 10:12.",
	},
	"docs.document.attachments": {
		path: "queue-limits.png",
		quote: "Queue length during the June trial",
	},
	"slack.conversation.thread": {
		path: "Message from Ada Lovelace",
		quote: "I renamed the route but left the old one redirecting, so nobody's bookmark breaks.",
	},
	"slack.conversation.files": {
		path: "release-notes.pdf",
		quote: "The old route redirects until the next release.",
	},
	"scm.linked-work-items": {
		path: "Issue #1402",
		quote: "Blocked by: the read model must expose the withholding reason.",
	},
	"scm.review-threads": {
		path: "Thread on ReviewRow.tsx",
		quote: "This row is doing two jobs — can the table and the card be one component?",
	},
	"scm.general-review-comments": {
		path: "Review by @grace",
		quote: "Approving once the terminology sweep lands.",
	},
	"workspace.project-inventory": {
		path: "webapp",
		quote: "React 19, TanStack Router, Tailwind 4, Vitest, Storybook 10.",
	},
	"outline.documents": {
		path: "Frontend conventions",
		quote: "Prefer one responsive component over a table and a card list.",
	},
	"hephaestus.check-history": {
		path: "Result from 3 July",
		quote: "The route exposed an internal pipeline term; raised then, and unchanged since.",
	},
	"hephaestus.feedback-history": {
		path: "Feedback sent on 3 July",
		quote: "You named the boundary after the storage model rather than the product concept.",
	},
};

function citation(sourceKind: string, overrides: Partial<EvidenceCitation> = {}): EvidenceCitation {
	const sample = CITATION_BY_KIND[sourceKind];
	if (!sample) {
		throw new Error(`No sample passage is written for evidence source ${sourceKind}`);
	}
	const { path, quote } = sample;
	const isDiff = sourceKind === "scm.pull-request.diff";
	return {
		sourceKind,
		hidden: null,
		sourcePath: `inputs/context/${sourceKind}.json`,
		path,
		quote,
		startLine: 12,
		endLine: quote.includes("\n") ? 13 : 12,
		side: isDiff ? "NEW" : null,
		commit: null,
		piece: null,
		verification: null,
		...overrides,
	};
}

const meta = preview.meta({
	component: CheckEvidence,
	parameters: { layout: "padded", chromatic: { viewports: [320, 1440] } },
	args: {
		citations: [
			citation("scm.pull-request.diff"),
			citation("scm.pull-request.diff", {
				path: "webapp/src/areas/reviews/runs/admin/CheckRows.tsx",
				side: "OLD",
				quote: '<TableHead scope="col">Verdict</TableHead>',
				startLine: 82,
				endLine: 82,
			}),
			citation("scm.review-threads"),
		],
	},
});

export const Default = meta.story({
	decorators: [
		(Story) => (
			<EvidenceOrigin value={gitlabMergeRequest.reference}>
				<Story />
			</EvidenceOrigin>
		),
	],
	play: async ({ canvas }) => {
		canvas.getByText("3 passages from 2 sources.");
		canvas.getByRole("heading", { name: "The code changes", level: 4 });
		canvas.getByRole("heading", { name: "Review threads on the code", level: 4 });
		canvas.getByText("webapp/src/areas/reviews/runs/admin/ReviewRow.tsx:12–13");
		canvas.getByText("Before");
		await expect(canvas.queryByText("scm.pull-request.diff")).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("button", { name: "Copy passage from ReviewRow.tsx" }),
		).toBeVisible();
		await expect(canvas.getByRole("blockquote")).toHaveTextContent("This row is doing two jobs");
		await expect(canvas.getByRole("button", { name: "Copy passage" })).toBeEnabled();
	},
});

// Keep expected labels independent of the registry so missing labels cannot agree with themselves.
export const EverySource = meta.story({
	args: {
		citations: knownEvidenceSourceKinds().map((kind) => citation(kind)),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas
				.getAllByRole("heading", { level: 4 })
				.map((heading) => heading.textContent)
				.sort(),
		).toEqual(
			[
				"Design in reading order",
				"Submitted selection",
				"File name and version",
				"Design pages and frames",
				"Frame contents",
				"Frame image",
				"File comments",
				"File versions",
				"The reviewed work itself",
				"CI checks and merge status",
				"The code changes",
				"Comments on the reviewed work",
				"Files and history in the repository",
				"The issue itself",
				"Comments on the issue",
				"Comments on the document",
				"The document itself",
				"Earlier versions of the document",
				"Images and files in the document",
				"The conversation",
				"Files in the conversation",
				"Linked issues and requests",
				"Review threads on the code",
				"Review comments",
				"What this project contains",
				"Referenced documents",
				"Earlier checks",
				"Feedback already sent",
			].sort(),
		);
		await expect(canvas.queryByText(/Message from Ada Lovelace:\d/u)).not.toBeInTheDocument();
	},
});

// Object coordinates identify serialized context; only a code locator names a place in the work.
export const LineNumbersOnlyWhereTheyAreReal = meta.story({
	args: {
		citations: [
			citation("scm.repository.tree"),
			citation("scm.pull-request.core", { path: "context/metadata.json", quote: '"body" : null' }),
		],
	},
	play: async ({ canvas }) => {
		canvas.getByText("webapp/src/domain/items/item-kinds.ts:12–13");
		// The object passage keeps its named source and its quote, and gains no coordinate.
		canvas.getByRole("heading", { name: "The reviewed work itself", level: 4 });
		await expect(canvas.getByText('"body" : null')).toBeVisible();
		await expect(canvas.queryByText(/context\/metadata\.json/u)).not.toBeInTheDocument();
		await expect(canvas.queryByText("Location not recorded")).not.toBeInTheDocument();
	},
});

// A withheld object passage has no location to keep, so the notice claims none.
export const RedactedObjectQuote = meta.story({
	args: {
		citations: [citation("scm.pull-request.core", { path: "context/metadata.json", quote: null })],
	},
	play: async ({ canvas, canvasElement }) => {
		canvas.getByText("Not quoted. The passage was withheld.");
		await expect(canvas.queryByText(/only its location was kept/u)).not.toBeInTheDocument();
		await expect(canvas.queryByText("Location not recorded")).not.toBeInTheDocument();
		await expect(canvasElement.querySelector("pre")).toBeNull();
	},
});

export const RedactedQuote = meta.story({
	args: {
		citations: [citation("scm.pull-request.diff", { quote: null })],
	},
	play: async ({ canvas, canvasElement }) => {
		canvas.getByText("Not quoted. The passage was withheld, so only its location was kept.");
		canvas.getByText("webapp/src/areas/reviews/runs/admin/ReviewRow.tsx:12–13");
		await expect(canvasElement.querySelector("pre")).toBeNull();
	},
});

export const UnknownSource = meta.story({
	args: {
		citations: [
			{
				sourceKind: "wiki.page.body",
				hidden: null,
				sourcePath: "inputs/context/wiki.json",
				path: "Onboarding",
				quote: "New reviewers shadow an existing reviewer for their first week.",
				startLine: 4,
				endLine: 4,
				side: null,
				commit: null,
				piece: null,
				verification: null,
			},
		],
	},
	play: async ({ canvas }) => {
		canvas.getByRole("heading", { name: "Another source", level: 4 });
		canvas.getByText("A source this version of the app has no description for.");
		await expect(canvas.queryByText(/wiki\.page/u)).not.toBeInTheDocument();
	},
});

export const NoEvidence = meta.story({
	args: { citations: [] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Nothing was quoted, so there is no passage to check this against."),
		).toBeVisible();
		await expect(canvas.queryByRole("heading")).not.toBeInTheDocument();
	},
});

export const Mobile = meta.story({
	args: {
		citations: [
			citation("scm.pull-request.diff", {
				path: "webapp/src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/items/$itemId/feedback.tsx",
				quote:
					"const detectionOutputRouteNameThatIsMuchLongerThanAnyMobileViewport = buildRouteName();",
			}),
		],
	},
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		canvas.getByRole("heading", { name: "The code changes", level: 4 });
		await expectNoPageOverflow();
	},
});

export const HistoricalSource = meta.story({
	args: {
		citations: [citation("scm.repository.tree", { commit: "b".repeat(40) })],
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("bbbbbbb")).toBeVisible();
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(canvas.getByRole("button", { name: "Copy cited commit hash" }));
			await expect(write).toHaveBeenCalledWith("b".repeat(40));
		} finally {
			write.mockRestore();
		}
	},
});

export const WithoutALocation = meta.story({
	args: {
		citations: [citation("scm.pull-request.diff", { path: null, startLine: null, endLine: null })],
	},
	play: async ({ canvas }) => {
		canvas.getByText("Location not recorded");
		await expect(canvas.queryByText(/:12/u)).not.toBeInTheDocument();
	},
});

export const HiddenSource = meta.story({
	args: { citations: [], hidden: true },
	play: async ({ canvas }) => {
		canvas.getByText(
			"Quoted evidence is hidden because access to its sources could not be verified.",
		);
		await expect(canvas.queryByText(/Nothing was quoted/u)).toBeNull();
	},
});
