import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { articleRef } from "@/integrations/items/token-fixtures";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { minutesBefore } from "@/stories/story-clock";

import { BoardSelection } from "./BoardSelection";
import { ReviewedItem } from "./evidence-scope";
import { EvidenceExcerpt } from "./EvidenceFrame";
import { FindingTargets, FindingTarget } from "./FindingTarget";
import {
	board,
	conversation,
	diff,
	discussion,
	feedback,
	header,
	messages,
	passage,
} from "./fixtures";

const meta = preview.meta({
	component: EvidenceExcerpt,
	subcomponents: { BoardSelection },
	parameters: { layout: "padded" },
	args: { state: { status: "ready", piece: diff } },
	render: (args) => (
		<div className="mx-auto max-w-2xl">
			<EvidenceExcerpt {...args} />
		</div>
	),
});

export const LineComment = meta.story({
	play: async ({ canvas, userEvent }) => {
		const target = await canvas.findByText("Selected new line", {}, { timeout: 5000 });
		await expect(target.parentElement).toHaveTextContent("43");
		await expect(canvas.getByText(diff.suggestion)).toBeVisible();
		await expect(canvas.queryByText("Applied")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Version" }));
		await expect(await canvas.findByText(diff.version)).toBeVisible();
	},
});

const examples = [
	["EV-02", "Resolved discussion", discussion],
	["EV-03", "Nearby messages", messages],
	["EV-04", "Document passage", passage],
	["EV-05", "Editor selection", board],
	["EV-06", "Stored header", header],
	["EV-07", "Feedback preview", feedback],
] as const;

/** Both columns use the same recorded occurrence. */
export const LightAndDark = meta.story({
	render: (args) => (
		<div className="mx-auto grid max-w-6xl gap-6">
			<ReviewFrame id="EV-01" label="Line comment and suggestion">
				<div className="w-full min-w-0">
					<EvidenceExcerpt {...args} />
				</div>
			</ReviewFrame>
			{examples.map(([id, label, piece]) => (
				<ReviewFrame key={id} id={id} label={label}>
					<div className="w-full min-w-0">
						<EvidenceExcerpt state={{ status: "ready", piece }} />
					</div>
				</ReviewFrame>
			))}
		</div>
	),
});

export const BeforeTheChange = meta.story({
	args: {
		state: {
			status: "ready",
			piece: {
				...diff,
				source: discussion.source,
				side: "OLD",
				path: "packages/timetable/src/international/overnight/ArrivalAfterServiceDayBoundary.ts",
				comment: undefined,
				suggestion: undefined,
			},
		},
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("-43", {}, { timeout: 5000 })).toBeVisible();
		await expect(canvas.queryByText("Suggested change")).toBeNull();
		await expectNoPageOverflow();
	},
});

export const ResolvedDiscussion = meta.story({
	args: { state: { status: "ready", piece: discussion } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const target = await canvas.findByText("Cited comment");
		await expect(target.closest("li")).toHaveTextContent("It leaves at 23:57");
		await expect(canvas.getByText("Resolved")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const OpenConversation = meta.story({
	args: { state: { status: "ready", piece: conversation } },
});

/** An absent decision has no status badge. */
export const NoRecordedResolution = meta.story({
	args: {
		state: {
			status: "ready",
			piece: { ...discussion, resolved: undefined, observedAt: undefined },
		},
	},
	play: async ({ canvas }) => {
		await canvas.findByText("Cited comment");
		await expect(canvas.queryByText(/^(?:Resolved|Open thread)$/u)).toBeNull();
	},
});

export const MessageInContext = meta.story({
	args: {
		state: { status: "ready", piece: messages },
		children: <p>The team can reproduce the date change.</p>,
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const target = await canvas.findByText("Cited message");
		const cited = target.closest("li");
		await expect(cited).toHaveTextContent("Rae Bell");
		await expect(cited).toHaveTextContent("The team can reproduce the date change.");
		await expect(cited).toHaveTextContent("The <time> element");
		await expect(cited?.querySelector("time")).toBeNull();
		await expect(canvas.queryByText(/The platform signs/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show context" }));
		await expect(canvas.getByText(/The platform signs/u)).toBeVisible();
		await expect(canvas.getByText("Cited message").closest("li")).toHaveTextContent(
			"The team can reproduce the date change.",
		);
		await expectNoPageOverflow();
	},
});

export const InTheDocument = meta.story({
	args: { state: { status: "ready", piece: passage } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const target = await canvas.findByText(passage.quote);
		await expect(target.tagName).toBe("MARK");
		await expect(canvas.getAllByText("Overnight service")).toHaveLength(1);
		await expectNoPageOverflow();
	},
});

export const UnregisteredTool = meta.story({
	args: {
		state: {
			status: "ready",
			piece: {
				kind: "PASSAGE",
				source: articleRef,
				headings: [],
				text: "Ask each person how their name should appear on the map.",
				quote: "on the map",
				omissions: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("Ask each person how their name should appear on the map."),
		).toBeVisible();
		await expect(canvas.getByText(articleRef.origin.name)).toBeVisible();
	},
});

/** Historical evidence can keep the quote without access to the rest of the document. */
export const QuoteOnly = meta.story({
	args: {
		state: {
			status: "ready",
			piece: {
				kind: "QUOTE",
				quote: passage.quote,
				omissions: ["The document has changed since this review."],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const EditorSelection = meta.story({
	args: { state: { status: "ready", piece: board } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const target = await canvas.findByText("Cited element");
		await expect(target.closest("li")).not.toHaveTextContent(/\bIn\b/u);
		await expect(canvas.getByText("Eastbound").closest("li")).toHaveTextContent(/In .+/u);
		await expect(target.closest("li")).toHaveTextContent("Arrive 00:04 on Saturday");
		await expect(canvas.getByText("7 minutes").closest("li")).toHaveTextContent(
			"From Depart 23:57 on Friday",
		);
		await expectNoPageOverflow();
	},
});

export const StoredHeader = meta.story({
	args: { state: { status: "ready", piece: header } },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("list", { name: "Checks" })).toHaveTextContent(
			"Unit tests",
		);
		await expectNoPageOverflow();
	},
});

export const Preview = meta.story({
	args: { state: { status: "ready", piece: feedback } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Preview of feedback from Hephaestus")).toBeVisible();
		await expect(canvas.queryByText(/Hephaestus sent feedback/u)).toBeNull();
	},
});
export const Sent = meta.story({
	args: {
		state: {
			status: "ready",
			piece: { ...feedback, source: diff.source, sentAt: minutesBefore(18) },
		},
	},
});
export const Unavailable = meta.story({
	args: { state: { status: "ready", piece: { kind: "UNAVAILABLE" } } },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Retry/u }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledTimes(1);
	},
});
export const Retrying = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: true, onRetry: fn() } },
});

const tooOld = "This message is too old to show here.";
export const ExpiredMessage = meta.story({
	args: {
		state: {
			status: "ready",
			piece: { ...messages, turns: [], selected: -1, omissions: [tooOld] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(tooOld)).toBeVisible();
		await expect(canvas.queryByText("This evidence isn’t available.")).toBeNull();
	},
});

export const RecordedDiscussion = meta.story({
	args: {
		state: {
			status: "ready",
			piece: {
				...diff,
				thread: { ...conversation, path: diff.path, line: diff.startLine, side: diff.side },
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(await canvas.findByText("Selected new line", {}, { timeout: 5000 })).toBeVisible();
		await expect(canvas.queryByText("Cited comment")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show discussion" }));
		await expect(await canvas.findByText("Cited comment")).toBeVisible();
		await expect(canvas.getByText(conversation.omissions[0] ?? "")).toBeVisible();
	},
});

const selected = messages.turns[messages.selected];
if (!selected) {
	throw new Error("The example needs a selected message.");
}
const messageAtSource = {
	...messages,
	turns: messages.turns.map((turn, index) => ({
		...turn,
		message: { ...turn.message, id: `${messages.source.id}/${index}.000001` },
	})),
};
const annotation = "The team can reproduce the date change.";

export const OnTheMessage = meta.story({
	args: { state: { status: "ready", piece: messageAtSource }, children: <p>{annotation}</p> },
	render: (args) => (
		<FindingTargets>
			<ReviewedItem value={messages.source}>
				<EvidenceExcerpt {...args} />
			</ReviewedItem>
			<p>{selected.text}</p>
			<FindingTarget messageTs={`${messages.selected}.000001`} text={selected.text} />
		</FindingTargets>
	),
	play: async ({ canvas }) => {
		const link = await canvas.findByRole("link", { name: "View message" });
		await expect(canvas.getAllByText(/I can reproduce it/u)).toHaveLength(1);
		const note = canvas.getByText(annotation);
		await expect(canvas.getByText(/I can reproduce it/u)).toAppearBefore(note);
		const target = link.ownerDocument.getElementById(link.getAttribute("href")?.slice(1) ?? "");
		await expect(target).toContainElement(note);
		await expect(target).toHaveAttribute("tabindex", "-1");
	},
});

export const EditedSinceReview = meta.story({
	args: { state: { status: "ready", piece: messageAtSource }, children: <p>{annotation}</p> },
	render: (args) => (
		<FindingTargets>
			<ReviewedItem value={messages.source}>
				<EvidenceExcerpt {...args} />
			</ReviewedItem>
			<p>It now shows Saturday.</p>
			<FindingTarget messageTs={`${messages.selected}.000001`} text="It now shows Saturday." />
		</FindingTargets>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Cited message")).toBeVisible();
		await expect(canvas.getByText(annotation)).toAppearBefore(
			canvas.getByText("It now shows Saturday."),
		);
		await expect(canvas.queryByRole("link", { name: "View message" })).toBeNull();
	},
});

export const RepeatedPassage = meta.story({
	args: {
		state: { status: "ready", piece: { ...passage, version: "42" } },
		children: <p>Include a date beside the departure too.</p>,
	},
	render: (args) => (
		<FindingTargets revision="42">
			<ReviewedItem value={passage.source}>
				<EvidenceExcerpt {...args} />
			</ReviewedItem>
			{["Departures", "Arrivals"].map((heading) => (
				<section key={heading}>
					<h2>{heading}</h2>
					<p>{passage.quote}</p>
					<FindingTarget passage={passage.quote} />
				</section>
			))}
		</FindingTargets>
	),
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("Include a date beside the departure too."),
		).toAppearBefore(canvas.getByText("Departures"));
		await expect(canvas.queryByRole("link", { name: "View passage" })).toBeNull();
	},
});
