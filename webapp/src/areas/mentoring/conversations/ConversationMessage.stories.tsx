import { useState } from "react";
import { expect, spyOn, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { header } from "@/integrations/citations/fixtures";
import { EvidenceReaderContext, type OwnReaderProps } from "@/integrations/citations/readers";
import { unavailable } from "@/integrations/items/token-fixtures";
import { formatTime } from "@/lib/dates";
import { parseSearch } from "@/lib/router-search";
import { pull } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import { ConversationMessage, type ConversationMessageProps } from "./ConversationMessage";
import { ConversationTimeline } from "./ConversationTimeline";
import {
	ready,
	ANSWER,
	ANSWER_WITH_FEEDBACK,
	DEVELOPER,
	EARLIER_RESULT_ID,
	QUESTION,
	SLACK_ANSWER,
	SLACK_QUESTION,
	WORKSPACE_SLUG,
} from "./fixtures";

function EarlierResult({ request, children }: OwnReaderProps) {
	return children({
		status: "ready",
		piece:
			request.checkId === EARLIER_RESULT_ID && request.locator.piece === "HEADER"
				? header
				: { kind: "UNAVAILABLE" },
	});
}

const meta = preview.meta({
	component: ConversationMessage,
	parameters: { layout: "padded" },
	args: { message: QUESTION, developer: DEVELOPER },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<EvidenceReaderContext
					value={{ workspaceSlug: WORKSPACE_SLUG, reader: "owner", Reader: EarlierResult }}
				>
					<Story />
				</EvidenceReaderContext>
			</div>
		),
	],
});

/** The developer's message, signed with their name. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const name = canvas.getByText("Ada Lovelace");
		await expect(name).toBeVisible();
		const avatar = name.closest("[data-slot=message]")?.querySelector("[data-slot=message-avatar]");
		if (!avatar) {
			throw new Error("Missing message avatar");
		}
		await expect(avatar).toHaveAttribute("aria-hidden", "true");
		const label = name.getBoundingClientRect();
		const image = avatar.getBoundingClientRect();
		await expect(
			Math.abs(label.top + label.height / 2 - (image.top + image.height / 2)),
		).toBeLessThan(1);
		await expect(canvas.queryByText("Slack")).toBeNull();
	},
});

/** A question about one line of a pull request links the work and the line. */
export const AboutWork = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...QUESTION,
			about: { itemId: "18", part: "file:src/retry/policy.ts:NEW:42", reference: pull },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Save the last stop/u })).toHaveAttribute(
			"href",
			`/w/${WORKSPACE_SLUG}/work/items/18?type=github.pull_request`,
		);
		await expect(canvas.getByRole("link", { name: "policy.ts:42" })).toHaveAttribute(
			"href",
			`/w/${WORKSPACE_SLUG}/work/items/18?type=github.pull_request#file:src/retry/policy.ts:NEW:42`,
		);
	},
});

/** Work that the reader can no longer open keeps no name, and its part keeps none either. */
export const AboutUnavailableWork = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...QUESTION,
			about: { itemId: "18", part: "file:src/retry/policy.ts", reference: unavailable },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("About")).toBeVisible();
		await expect(canvas.getByText(QUESTION.text)).toBeVisible();
		await expect(canvas.queryByText("policy.ts")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** Hephaestus's headings stand out from its text, one level below the heading the message sits under. */
export const Answer = meta.story({
	args: { message: { ...ANSWER, text: SLACK_ANSWER.text } },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Hephaestus", { exact: true })).toBeVisible();
		await expect(canvas.getByText("AI", { exact: true })).toBeVisible();
		// A stored answer never fades in, on its first paint or a remount.
		await expect(canvasElement.querySelector("[data-sd-animate]")).toBeNull();
		const heading = canvas.getByRole("heading", { level: 3, name: "Why" });
		await expect(Number(getComputedStyle(heading).fontWeight)).toBeGreaterThanOrEqual(600);
	},
});

/** Even two answers that link to the same feedback in the same second have distinct source buttons. */
export const LinkOnlyAnswers = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...ANSWER_WITH_FEEDBACK,
			text: "",
			links: ANSWER_WITH_FEEDBACK.links.filter((link) => link.kind === "FEEDBACK"),
			used: {
				recorded: true,
				cited: true,
				read: [],
				couldNotCheck: [],
				refs: [],
			},
		},
	},
	render: (args) => {
		const second = {
			...ANSWER_WITH_FEEDBACK,
			...args.message,
			id: "2da6c819-75a8-4c84-bb79-dc051f4cead1",
			seq: ANSWER_WITH_FEEDBACK.seq + 2,
			turnId: "7d57316d-1eb8-43d3-ab40-373bed931d80",
		};
		return (
			<div className="h-96">
				<ConversationTimeline
					label="Your conversation"
					workspaceSlug={WORKSPACE_SLUG}
					developer={DEVELOPER}
					state={ready({ entries: [{ ...ANSWER_WITH_FEEDBACK, ...args.message }, second] })}
				/>
			</div>
		);
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link", { name: "Your feedback on this work" })).toHaveLength(
			2,
		);
		for (const position of [1, 2]) {
			const subject = `Hephaestus, ${formatTime(ANSWER_WITH_FEEDBACK.createdAt)}, message ${position}`;
			await expect(
				canvas.getByRole("button", { name: `What Hephaestus used (${subject})` }),
			).toBeVisible();
			await expect(canvas.getByRole("button", { name: `Copy message (${subject})` })).toBeEnabled();
		}
	},
});

/** Written in Slack: the header says where, so the reader knows the conversation moved. */
export const Slack = meta.story({
	args: { message: SLACK_QUESTION },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Slack")).toBeVisible();
	},
});

/** Edited in Slack after it was sent. */
export const Edited = meta.story({
	args: { message: { ...SLACK_QUESTION, editedAt: minutesBefore(35) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("(edited)")).toBeVisible();
	},
});

/**
 * Hephaestus's words, then each result, problem or feedback it showed, in Hephaestus's words and in the order
 * Hephaestus linked it, with a link to the developer's feedback on the work it is about.
 */
export const FeedbackLinks = meta.story({
	args: { message: ANSWER_WITH_FEEDBACK, workspaceSlug: WORKSPACE_SLUG },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/but not why it beat invalidating on write/u, { selector: "p" }),
		).toBeVisible();
		await expect(
			canvas.getByText(/add one line on why the cache beats/u, { selector: "p" }),
		).toBeVisible();
		await expect(canvas.getByText(/explained its decision well/u, { selector: "p" })).toBeVisible();
		const problem = within(canvas.getByRole("group", { name: "Problem" }));
		const history = problem.getByRole<HTMLAnchorElement>("link", {
			name: "Checks on this work",
		});
		const search = parseSearch(new URL(history.href).search);
		await expect(search.checkWork).toBe("421");
		await expect(search.check).toBeUndefined();
		await expect(canvas.getByRole("group", { name: "Feedback" })).toHaveTextContent(
			"Before you merge",
		);
		await expect(canvas.getByRole("group", { name: "Check" })).toHaveTextContent(
			"earlier pull request",
		);
		// Only the problem and the feedback name an item in the conversation entry.
		const links = canvas.getAllByRole("link", { name: "Your feedback on this work" });
		await expect(links.map((link) => link.getAttribute("href"))).toStrictEqual([
			"/w/aet/work/items/421#feedback",
			"/w/aet/work/items/433#feedback",
		]);

		const work = within(await canvas.findByRole("figure"));
		await expect(await work.findByText(header.source.title)).toBeVisible();
	},
});

const check = {
	id: EARLIER_RESULT_ID,
	kind: "CHECK",
	available: true,
	itemUnavailable: false,
	itemId: 418,
	practiceSlug: "explain-decisions",
	text: "You explained why overnight trips need both dates.",
};

export const CheckOnWork = meta.story({
	args: { workspaceSlug: WORKSPACE_SLUG, message: { ...ANSWER, text: "", links: [check] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole<HTMLAnchorElement>("link", { name: "Open check" });
		const destination = new URL(link.href);
		await expect(destination.pathname).toBe("/w/aet/practices");
		// The profile records a read when it loads, so a browser assistant asks first (ADR 0170).
		await expect(link).toHaveAttribute(
			"data-agent-confirm",
			"Opens your practices and records that you have seen the feedback on them.",
		);
		const search = parseSearch(destination.search);
		await expect(search.detail).toContain("practice:explain-decisions");
		await expect(search.check).toBe(EARLIER_RESULT_ID);
		await expect(search.checkWork).toBe("418");
		await expect(canvas.getByRole("link", { name: "Your feedback on this work" })).toHaveAttribute(
			"href",
			"/w/aet/work/items/418#feedback",
		);

		await expect(await canvas.findByText(header.source.title)).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const SourceWithoutWork = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...ANSWER,
			text: "",
			links: [
				{
					...check,
					kind: "PROBLEM",
					itemId: undefined,
					text: "The explanation leaves out the alternative.",
				},
				{ ...check, kind: "FUTURE_KIND", text: "A note from an earlier conversation." },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveTextContent("Practice guide");
		await expect(canvas.getByRole("group", { name: "Source" })).toHaveTextContent(
			"A note from an earlier conversation.",
		);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const DifferentWorkspace = meta.story({
	args: { workspaceSlug: "elsewhere", message: { ...ANSWER, text: "", links: [check] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const AccessLostOnOpen = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...ANSWER,
			text: "",
			links: [{ ...check, id: "f17888af-1127-42d2-b570-d668cbb436ed" }],
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("This evidence isn’t available.")).toBeVisible();
		await expect(canvas.queryByText(header.source.title)).toBeNull();
	},
});

export const CopyVisibleWords = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...ANSWER,
			text: "Here is the check.",
			links: [
				check,
				{
					...check,
					kind: "FEEDBACK",
					available: false,
					itemUnavailable: false,
					text: "Former words",
				},
			],
		},
	},
	render: ({ message }) => (
		<div className="h-96">
			<ConversationTimeline
				label="Your conversation"
				workspaceSlug={WORKSPACE_SLUG}
				developer={DEVELOPER}
				state={ready({ entries: [{ ...ANSWER, ...message }] })}
			/>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Former words")).toBeNull();
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(canvas.getByRole("button", { name: /^Copy message/u }));
			await expect(write).toHaveBeenCalledWith(`Here is the check.\n\n${check.text}`);
		} finally {
			write.mockRestore();
		}
	},
});

/**
 * A link whose source the developer can no longer read arrives with its kind and id only. It shows one line that
 * names none of it: no former words and no link to its work. The other links stay.
 */
export const UnavailableLink = meta.story({
	args: {
		message: {
			...ANSWER_WITH_FEEDBACK,
			links: ANSWER_WITH_FEEDBACK.links.map((link) =>
				link.kind === "PROBLEM"
					? { id: link.id, kind: link.kind, available: false, itemUnavailable: false }
					: link,
			),
		},
		workspaceSlug: WORKSPACE_SLUG,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/but not why it beat invalidating on write/u)).toBeNull();
		await expect(canvas.getByText("This source is no longer available.")).toBeVisible();
		await expect(
			canvas.getByText(/add one line on why the cache beats/u, { selector: "p" }),
		).toBeVisible();
		await expect(canvas.getByText(/explained its decision well/u)).toBeVisible();
		const links = canvas.getAllByRole("link", { name: "Your feedback on this work" });
		await expect(links.map((link) => link.getAttribute("href"))).toStrictEqual([
			"/w/aet/work/items/433#feedback",
		]);
	},
});

/**
 * An answer whose only content was a source the developer can no longer read keeps its row, so its thread, receipt and
 * status stay reachable. It shows only the line that the source is gone, with no former words and no link.
 */
export const AnswerWithOnlyAnUnavailableLink = meta.story({
	args: {
		message: {
			...ANSWER_WITH_FEEDBACK,
			text: "",
			links: [
				{
					id: "8b2e4d6f-1a3c-4e5b-9d7f-0c2e4a6b8d1f",
					kind: "FEEDBACK",
					available: false,
					itemUnavailable: false,
				},
			],
		},
		workspaceSlug: WORKSPACE_SLUG,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus", { exact: true })).toBeVisible();
		await expect(canvas.getByText("This source is no longer available.")).toBeVisible();
		await expect(canvas.queryByText(/add one line on why the cache beats/u)).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const UnavailableCheck = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: {
			...ANSWER_WITH_FEEDBACK,
			text: "",
			links: [{ ...check, available: false }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This source is no longer available.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** Without the workspace, Hephaestus's words stay, and nothing links. */
export const FeedbackLinksUnlinked = meta.story({
	args: { message: ANSWER_WITH_FEEDBACK },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Show work details" })).toBeNull();
		await expect(
			canvas.getByText(/but not why it beat invalidating on write/u, { selector: "p" }),
		).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** A follow-up from the same author moments later drops the avatar and the header, but still names them to a screen reader. */
export const Grouped = meta.story({
	args: { grouped: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("AL")).toBeNull();
		await expect(canvas.getByText(/^Ada Lovelace, /u)).toHaveClass("sr-only");
	},
});

/** Every answer keeps its author and AI disclosure, including a follow-up beside another answer. */
export const GroupedAnswer = meta.story({
	args: { message: ANSWER, grouped: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus", { exact: true })).toBeVisible();
		await expect(canvas.getByText("AI", { exact: true })).toBeVisible();
	},
});

/** The developer deleted it. The row stays, so the answers around it still read in order. */
export const Deleted = meta.story({
	args: {
		workspaceSlug: WORKSPACE_SLUG,
		message: { ...QUESTION, deleted: true, text: "", links: [check] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This message was deleted.")).toBeVisible();
		await expect(canvas.queryByText(check.text)).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const EarlierMessage = meta.story({
	args: {
		message: {
			...ANSWER,
			surface: "SYSTEM",
			turnId: undefined,
			text: "Weekly digest for 5–11 October 2026.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Weekly digest for 5–11 October 2026.")).toBeVisible();
		await expect(canvas.queryByText("What Hephaestus used")).toBeNull();
		await expect(canvas.queryByText("AI")).toBeNull();
	},
});

/**
 * Hephaestus's words can quote text a teammate wrote. Neither they nor a shown result can make the browser
 * load an image, so nothing the page renders sends the conversation to another address.
 */
export const UntrustedText = meta.story({
	args: {
		message: {
			...ANSWER_WITH_FEEDBACK,
			text: [
				"Here is the summary. ![summary](https://x.example/p?d=secret)",
				"",
				'<img src="https://x.example/q?d=secret" alt="raw">',
			].join("\n"),
			links: ANSWER_WITH_FEEDBACK.links.map((link) => ({
				...link,
				text: `${link.text ?? ""} ![chart](https://x.example/r?d=secret)`,
			})),
		},
		workspaceSlug: WORKSPACE_SLUG,
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText(/Here is the summary/u)).toBeVisible();
		await expect(canvas.getByText(/a five-minute cache/u)).toBeVisible();
		await expect(canvasElement.querySelectorAll('img[src*="x.example"]')).toHaveLength(0);
	},
});

/** Still arriving: a construct Hephaestus has not closed yet already renders as written. */
export const Streaming = meta.story({
	args: {
		message: { ...ANSWER, text: "Your team asks for pull request descriptions that **explain" },
		streaming: true,
	},
	play: async ({ canvas }) => {
		const explain = canvas.getByText("explain");
		await expect(Number(getComputedStyle(explain).fontWeight)).toBeGreaterThanOrEqual(600);
		await expect(canvas.queryByText(/\*\*/u)).toBeNull();
	},
});

const STREAMED_CHUNKS = [
	"Your team asks for pull request",
	" descriptions that explain why.",
	"\n\nTwo of yours this week left the reason out.",
];

/** The answer as the stream delivers it, one more chunk at each press of Next. */
function StreamingAnswer(props: ConversationMessageProps) {
	const [chunks, setChunks] = useState(1);
	return (
		<div className="flex flex-col gap-3">
			<Button
				variant="outline"
				className="self-start"
				onClick={() => setChunks((count) => count + 1)}
			>
				Next
			</Button>
			<ConversationMessage
				{...props}
				message={{ ...ANSWER, text: STREAMED_CHUNKS.slice(0, chunks).join("") }}
				streaming
			/>
		</div>
	);
}

/**
 * A streaming answer fades in each paragraph once, as it is appended, with no span per word. Words
 * that grow the same paragraph keep its element, so they do not fade it again. The story tests run
 * with reduced motion, as for a reader who asked for it, so they see no fade at all.
 */
export const StreamingFadesEachNewBlock = meta.story({
	render: (args) => <StreamingAnswer {...args} />,
	play: async ({ canvas, canvasElement }) => {
		const first = canvas.getByText("Your team asks for pull request");
		await expect(matchMedia("(prefers-reduced-motion: reduce)").matches).toBe(true);
		await expect(getComputedStyle(first).animationName).toBe("none");

		await userEvent.click(canvas.getByRole("button", { name: "Next" }));
		await expect(
			canvas.getByText("Your team asks for pull request descriptions that explain why."),
		).toBe(first);

		await userEvent.click(canvas.getByRole("button", { name: "Next" }));
		const second = canvas.getByText("Two of yours this week left the reason out.");
		await expect(second).not.toBe(first);
		await expect(getComputedStyle(second).animationName).toBe("none");
		await expect(canvasElement.querySelector("[data-sd-animate]")).toBeNull();
	},
});
