import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin's build reads the same file.
import mark from "../../../../docs/public/img/brand/figma-plugin-icon-128.png?inline";
// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin owns the panel's words.
import { WHOLE_TABLE_NOTE } from "../../../../figma-plugin/src/preview";
import {
	byId,
	type ReportShow,
	relaunchText,
	reviewRenderer,
	showHeaders,
	showSamples,
	// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin has no React entry.
} from "../../../../figma-plugin/src/review-view";
// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin owns the panel template and its renderer.
import template from "../../../../figma-plugin/src/ui.html?raw";

type View = Parameters<ReturnType<typeof reviewRenderer>>[0];
type Review = View["reviews"][number];

const meta = preview.meta({
	parameters: {
		docs: {
			description: {
				component:
					"Preview each step of a review in the Figma plugin. These examples use the plugin template and work without a Figma session.",
			},
		},
		layout: "centered",
	},
});

type State =
	| "connect"
	| "design"
	| "ready"
	| "relaunch"
	| "marked"
	| "cell"
	| "empty"
	| "error"
	| "delete"
	| "copy"
	| "fresh"
	| "noPractice"
	| keyof typeof reviews;

const badges = [
	{ tag: "h3", text: "Outcome" },
	{ tag: "span", kind: "outcome", code: "MET", text: "Met" },
	{ tag: "span", kind: "outcome", code: "NOT_MET", text: "Not met" },
	{ tag: "span", kind: "outcome", code: "DOES_NOT_APPLY", text: "Does not apply" },
	{ tag: "span", kind: "outcome", code: "COULD_NOT_DETERMINE", text: "Could not determine" },
	{ tag: "h3", text: "Severity" },
	{ tag: "span", kind: "severity", code: "CRITICAL", text: "Critical" },
	{ tag: "span", kind: "severity", code: "MAJOR", text: "Major" },
	{ tag: "span", kind: "severity", code: "MINOR", text: "Minor" },
	{ tag: "span", kind: "severity", code: "TRIVIAL", text: "Trivial" },
	{ tag: "span", kind: "severity", code: "FUTURE", text: "For discussion" },
] as const;

const observations: Review["observations"] = [
	{ tag: "h3", text: "Name who is affected" },
	{ tag: "span", kind: "outcome", code: "NOT_MET", text: "Not met" },
	{
		tag: "p",
		text: "Riders want a nearby bike. The repair crew needs a safe place to collect it.",
	},
	{ tag: "h4", text: "On the board" },
	{ tag: "small", text: "Sticky note: Find a bike" },
	{ tag: "button", text: "Show in file", nodes: ["1:2"] },
	{ tag: "span", kind: "severity", code: "MINOR", text: "Minor" },
	{ tag: "aside", text: "Nothing says how a parked bike affects someone walking past." },
	{ tag: "h3", text: "Follow the whole trip" },
	{ tag: "span", kind: "outcome", code: "MET", text: "Met" },
	{ tag: "p", text: "The board follows the rider from pickup to return." },
];

const feedback: Review = {
	reviewId: "2",
	time: "18 Dec 2026, 09:12",
	open: true,
	lines: [
		{ tag: "h3", text: "Name who is affected" },
		{
			tag: "p",
			text: "Your board shows what riders need. Add the people who walk past a parked bike: show how it affects someone with a stroller.",
		},
	],
	observations,
};
const earlier: Review = {
	reviewId: "1",
	time: "11 Dec 2026, 14:30",
	open: false,
	lines: [],
	observations: [],
};
const without = (text: string, reason: string): Review => ({
	...feedback,
	lines: [
		{ tag: "p", text },
		{ tag: "p", text: reason },
	],
	observations: [],
});

/** The reviews of the board in each state that shows some. */
const reviews = {
	feedback: [feedback],
	earlier: [feedback, earlier],
	badges: [{ ...feedback, lines: [...badges], observations: [] }],
	running: [
		without(
			"Review running",
			"Hephaestus is still reviewing this version. Its results appear here once it records them.",
		),
	],
	heldBack: [
		without(
			"Review partly complete",
			"Hephaestus did not finish this review, or it held back what it found. That says nothing about your work.",
		),
	],
	failed: [
		without(
			"Review failed",
			"This review failed before it recorded a result. That says nothing about your work.",
		),
	],
} satisfies Record<string, Review[]>;

const shownReviews: Partial<Record<State, Review[]>> = {
	...reviews,
	error: reviews.feedback,
	delete: reviews.feedback,
	fresh: reviews.feedback,
	noPractice: reviews.feedback,
};

/** Render the plugin document without starting its Figma bridge or its sign-in flow. */
function panel(state: State, dark = false) {
	const root = new DOMParser().parseFromString(
		template.replace("figma-plugin-icon-128.png", mark),
		"text/html",
	);
	root.querySelector("script")?.remove();
	const colors = root.documentElement.style;
	colors.setProperty("--figma-color-bg-success-tertiary", dark ? "#0a4c26" : "#cff7d3");
	colors.setProperty("--figma-color-bg-danger-tertiary", dark ? "#60332a" : "#ffe2e0");
	colors.setProperty("--figma-color-bg-warning-tertiary", dark ? "#5c4100" : "#fff1c2");
	if (dark) {
		root.documentElement.className = "figma-dark";
		colors.cssText +=
			"--figma-color-bg:#2c2c2c;--figma-color-text:#fff;--figma-color-text-secondary:#ccc;--figma-color-border:#515151;--figma-color-bg-secondary:#383838;--figma-color-bg-brand-tertiary:#213e55";
	}
	const action = byId("session-action", HTMLButtonElement, root);
	action.hidden = false;
	byId("editor-note", HTMLElement, root).hidden = state !== "design";
	if (state !== "connect" && state !== "design") {
		action.textContent = "Sign out";
		byId("session-status", HTMLElement, root).textContent = "Connected to Hephaestus";
	}
	if (state === "relaunch") {
		byId("relaunch", HTMLElement, root).hidden = false;
	}
	if (state === "marked") {
		byId("relaunch", HTMLElement, root).hidden = false;
		byId("relaunch-remove", HTMLElement, root).hidden = true;
		byId("relaunch-status", HTMLElement, root).textContent = relaunchText.added;
	}
	if (state === "ready" || state === "relaunch") {
		byId("preview", HTMLElement, root).hidden = false;
		byId("preview-heading", HTMLElement, root).textContent =
			"Bike share · Table, 4 rows × 7 columns · 3 notes";
		byId("preview-status", HTMLElement, root).textContent = "32 items included.";
		showSamples(root, ["Find a bike", "Ride to work", "Report a fault"]);
		showHeaders(root, [{ included: true, headers: { row: true, column: true } }]);
	}
	if (state === "cell") {
		byId("preview", HTMLElement, root).hidden = false;
		byId("preview-heading", HTMLElement, root).textContent = "Table, 3 rows × 3 columns";
		byId("preview-status", HTMLElement, root).textContent = "13 items included.";
		const note = root.createElement("li");
		note.textContent = WHOLE_TABLE_NOTE;
		byId("preview-notes", HTMLUListElement, root).append(note);
		showHeaders(root, [{ included: true, headers: { row: true, column: false } }]);
	}
	if (state === "empty") {
		byId("selection", HTMLElement, root).textContent = "Select the work you want feedback on.";
	}
	drawReview(root, state);
	return (
		<iframe
			title={dark ? "FigJam panel in dark mode" : "FigJam panel"}
			sandbox="allow-same-origin"
			width="400"
			height={state === "badges" ? 720 : 560}
			srcDoc={root.documentElement.outerHTML}
		/>
	);
}

const messages: Partial<Record<State, string>> = {
	error: "We could not read the feedback on this board just now. We will try again.",
	noPractice: "This workspace has no practice that gives feedback on a board.",
};

const noActions: Parameters<typeof reviewRenderer>[1] = {
	show: (_nodes, report) => report("shown"),
	showReview: () => undefined,
	choosePractice: () => undefined,
};

function drawReview(root: Document, state: State, actions = noActions) {
	const shown = shownReviews[state] ?? [];
	const remaining = shown.length > 0 ? "offered" : "none";
	const canSubmit = ["ready", "relaunch", "cell"].includes(state);
	reviewRenderer(
		root,
		actions,
	)({
		visible: state !== "connect" && state !== "design",
		workspaces: [{ value: "studio", label: "Design studio" }],
		workspace: "studio",
		practices: [
			{ value: "1", label: "Name who is affected", checked: true },
			{ value: "2", label: "Follow the whole trip", checked: true },
		],
		canSubmit,
		locked: false,
		message: messages[state] ?? "",
		retry: false,
		checkAgain: ["error", "running"].includes(state),
		deletion: state === "delete" ? "asked" : remaining,
		fresh: state === "fresh" ? "asked" : remaining,
		copyOf: state === "copy" ? "Bike share" : undefined,
		form: state !== "copy" && state !== "noPractice",
		announcement: "",
		reviews: shown,
	});
}

/** The document inside the panel's frame, once `selector` finds something in it. */
async function frameDocument(frame: HTMLElement, selector: string) {
	return waitFor(() => {
		if (!(frame instanceof HTMLIFrameElement) || !frame.contentDocument?.querySelector(selector)) {
			throw new Error("Waiting for the panel");
		}
		return frame.contentDocument;
	});
}

export const Connect = meta.story({ render: () => panel("connect") });
/** The plugin also opens in Figma Design, where it reads nothing: it says so before the member connects. */
export const FigmaDesignFile = meta.story({
	render: () => panel("design"),
	play: async ({ canvas }) => {
		const frame = canvas.getByTitle("FigJam panel");
		const note = await waitFor(() => {
			const element =
				frame instanceof HTMLIFrameElement
					? frame.contentDocument?.getElementById("editor-note")
					: undefined;
			if (!element) {
				throw new Error("Waiting for the panel");
			}
			return element;
		});
		await expect(note).toBeVisible();
		await expect(note).toHaveTextContent("Open a FigJam board to get feedback.");
	},
});
export const Empty = meta.story({ render: () => panel("empty") });
export const ErrorState = meta.story({ render: () => panel("error") });
export const DarkReady = meta.story({ render: () => panel("ready", true) });
export const Ready = meta.story({
	render: () => panel("ready"),
	play: async ({ canvas, userEvent }) => {
		const frame = canvas.getByTitle("FigJam panel");
		if (!(frame instanceof HTMLIFrameElement)) {
			throw new TypeError("Expected the panel frame");
		}
		const summary = await waitFor(() => {
			const element = frame.contentDocument?.querySelector("#preview summary");
			if (!element) {
				throw new Error("Waiting for the preview");
			}
			return element;
		});
		await expect(summary.parentElement).not.toHaveAttribute("open");
		const headers = summary.ownerDocument.getElementById("preview-headers");
		await expect(headers).toBeVisible();
		await expect(headers).toHaveTextContent("The first row and column hold headers.");
		await expect(summary).toHaveAccessibleName("Review selection and headers");
		showHeaders(summary.ownerDocument, []);
		await expect(headers).not.toBeVisible();
		await expect(summary).toHaveAccessibleName("Review selection");
		showHeaders(summary.ownerDocument, [{ included: true, headers: { row: true, column: true } }]);
		await userEvent.click(summary);
		await expect(summary.parentElement).toHaveAttribute("open");
		const root = summary.ownerDocument;
		const submit = root.querySelector<HTMLButtonElement>("#review-submit button");
		submit?.focus();
		await expect(root.activeElement).toBe(submit);
		drawReview(root, "feedback");
		await expect(root.activeElement).toBe(submit);
		drawReview(root, "ready");
		// No selected item carries the relaunch button here.
		await expect(root.getElementById("relaunch")).not.toBeVisible();
	},
});
/** Any member who selects an item that carries the plugin's relaunch button can take the button off. */
export const RemoveReviewButton = meta.story({
	render: () => panel("relaunch"),
	play: async ({ canvas }) => {
		const frame = canvas.getByTitle("FigJam panel");
		if (!(frame instanceof HTMLIFrameElement)) {
			throw new TypeError("Expected the panel frame");
		}
		const control = await waitFor(() => {
			const element = frame.contentDocument?.getElementById("relaunch-remove");
			if (!element) {
				throw new Error("Waiting for the panel");
			}
			return element;
		});
		await expect(control).toBeVisible();
		await expect(control).toHaveAccessibleName("Remove the review button from the selected work");
		await expect(control.ownerDocument.getElementById("relaunch-status")).toHaveTextContent("");
	},
});
/** After Get feedback, the panel says that the reviewed item now carries the button, and how to find it. */
export const ReviewButtonAdded = meta.story({
	render: () => panel("marked"),
	play: async ({ canvas }) => {
		const frame = canvas.getByTitle("FigJam panel");
		if (!(frame instanceof HTMLIFrameElement)) {
			throw new TypeError("Expected the panel frame");
		}
		const status = await waitFor(() => {
			const element = frame.contentDocument?.getElementById("relaunch-status");
			if (!element) {
				throw new Error("Waiting for the panel");
			}
			return element;
		});
		await expect(status).toHaveTextContent(relaunchText.added);
		await expect(status.ownerDocument.getElementById("relaunch-remove")).not.toBeVisible();
	},
});
/** One selected table cell: Hephaestus reads the whole table and says so in the preview. */
export const TableCellSelected = meta.story({
	render: () => panel("cell"),
	play: async ({ canvas }) => {
		const frame = canvas.getByTitle("FigJam panel");
		if (!(frame instanceof HTMLIFrameElement)) {
			throw new TypeError("Expected the panel frame");
		}
		const notes = await waitFor(() => {
			const element = frame.contentDocument?.getElementById("preview-notes");
			if (!element) {
				throw new Error("Waiting for the preview");
			}
			return element;
		});
		await expect(notes).toBeVisible();
		await expect(notes).toHaveTextContent(WHOLE_TABLE_NOTE);
	},
});
/** The board's feedback shows without a new request, and the results behind it stay closed. */
export const Feedback = meta.story({
	render: () => panel("feedback"),
	play: async ({ canvas }) => {
		const root = await frameDocument(canvas.getByTitle("FigJam panel"), "#review-list article");
		await expect(root.querySelector("#review-list")).toHaveTextContent("18 Dec 2026, 09:12");
		await expect(root.querySelector("details.observations > summary")).toHaveTextContent("Results");
		await expect(root.querySelector("details.observations")).not.toHaveAttribute("open");
	},
});
export const EarlierReviews = meta.story({
	render: () => panel("earlier"),
	play: async ({ canvas, userEvent }) => {
		const root = await frameDocument(canvas.getByTitle("FigJam panel"), "details.earlier");
		const showReview = fn();
		drawReview(root, "earlier", { ...noActions, showReview });
		await userEvent.click(root.querySelector("details.earlier > summary") ?? root.body);
		await expect(root.querySelector("details.earlier")).toHaveAttribute("open");
		await waitFor(async () => expect(showReview).toHaveBeenCalledWith("1", true));
	},
});
export const ShowInFile = meta.story({
	render: () => panel("feedback"),
	play: async ({ canvas, userEvent }) => {
		const root = await frameDocument(canvas.getByTitle("FigJam panel"), "article button");
		let reply: ReportShow | undefined;
		drawReview(root, "feedback", {
			...noActions,
			show: (_nodes, report) => {
				reply = report;
			},
		});
		await userEvent.click(root.querySelector("details.observations > summary") ?? root.body);
		const button = root.querySelector("article button");
		if (!button) {
			throw new Error("Missing citation button");
		}
		await expect(button).toHaveAccessibleName("Show in file");
		const status = button.nextElementSibling;
		for (const [result, text] of [
			["failed", "Try again."],
			["shown", "Selected in the file."],
			["partial", "Some cited elements are missing"],
			["missing", "The cited elements are missing"],
		] as const) {
			await userEvent.click(button);
			await expect(status).toHaveTextContent("Finding cited elements…");
			reply?.(result);
			await expect(status).toHaveTextContent(text);
		}
	},
});
export const ReviewRunning = meta.story({ render: () => panel("running") });
export const ReviewHeldBack = meta.story({
	render: () => panel("heldBack"),
	play: async ({ canvas }) => {
		const root = await frameDocument(canvas.getByTitle("FigJam panel"), "#review-list article");
		await expect(root.querySelector("#review-list")).toHaveTextContent(
			"did not finish this review, or it held back what it found",
		);
		await expect(root.getElementById("review-check")).not.toBeVisible();
	},
});
export const ReviewFailed = meta.story({ render: () => panel("failed") });
export const DeleteAsked = meta.story({ render: () => panel("delete") });
export const DarkFeedback = meta.story({ render: () => panel("feedback", true) });
export const BadgeTones = meta.story({
	render: () => (
		<div className="flex flex-wrap justify-center gap-4">
			{panel("badges")}
			{panel("badges", true)}
		</div>
	),
});
/** The file has another name than when its board got its first review: nothing shows before the answer. */
export const CopiedFile = meta.story({
	render: () => panel("copy"),
	play: async ({ canvas }) => {
		const root = await frameDocument(canvas.getByTitle("FigJam panel"), "#review-copy");
		await expect(root.getElementById("review-copy")).toHaveTextContent(
			"Is this a copy of “Bike share”?",
		);
		await expect(root.getElementById("review-form")).not.toBeVisible();
		await expect(root.getElementById("reviews")).not.toBeVisible();
	},
});
export const StartFresh = meta.story({ render: () => panel("fresh") });
/** Without a practice for boards only the sentence stays, and earlier feedback still shows. */
export const NoPractice = meta.story({
	render: () => panel("noPractice"),
	play: async ({ canvas }) => {
		const root = await frameDocument(canvas.getByTitle("FigJam panel"), "#review-list article");
		await expect(root.getElementById("review-form")).not.toBeVisible();
		await expect(root.getElementById("reviews")).toBeVisible();
	},
});
