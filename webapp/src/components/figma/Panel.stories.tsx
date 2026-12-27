import { expect, waitFor } from "storybook/test";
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

/** The result lines that the panel renders. */
type Lines = Parameters<ReturnType<typeof reviewRenderer>>[0]["result"];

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
	| "versions"
	| "relaunch"
	| "marked"
	| "cell"
	| "empty"
	| "waiting"
	| "error"
	| "feedback"
	| "found"
	| "badges"
	| keyof typeof unobserved;

/** A review that shows no observation, with the status and the reason that the server sends for it. */
const unobserved = {
	running: [
		"Review running",
		"Hephaestus is still reviewing this version. Its observations appear here once it records them.",
	],
	heldBack: [
		"Review partly complete",
		"Hephaestus did not finish this review, or it held back what it found. That says nothing about your work.",
	],
	failed: [
		"Review failed",
		"This review failed before it recorded an observation. That says nothing about your work.",
	],
} as const;

function isUnobserved(state: State): state is keyof typeof unobserved {
	return state in unobserved;
}

/** The sample lines of a state other than feedback: the badges, or a review without observations. */
function sampleLines(state: State) {
	if (state === "badges") {
		return [...badges];
	}
	return isUnobserved(state) ? [...unobservedLines(state)] : [];
}

function unobservedLines(state: keyof typeof unobserved) {
	const [status, reason] = unobserved[state];
	return [
		{ tag: "h2", text: "Review of Bike share, version 2" },
		{ tag: "p", text: status },
		{ tag: "p", text: "Only current members of your team can see this review’s observations." },
		{ tag: "p", text: reason },
	] as const;
}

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
	if (state === "ready" || state === "versions" || state === "relaunch") {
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
			height={state === "badges" ? 640 : 520}
			srcDoc={root.documentElement.outerHTML}
		/>
	);
}

function drawReview(
	root: Document,
	state: State,
	show: Parameters<typeof reviewRenderer>[1] = (_nodes, report) => report("shown"),
) {
	const results: Partial<Record<State, Lines>> = {
		found: [
			{ tag: "h2", text: "Latest review of Bike share, 18 Dec 2026, 09:12" },
			{ tag: "p", text: "Review complete" },
			{ tag: "p", text: "Only Team Wheelie can read this." },
			{ tag: "h3", text: "Stakeholders" },
			{ tag: "span", kind: "outcome", code: "MET", text: "Met" },
			{ tag: "p", text: "You name the riders, the repair crew and the people walking past." },
		],
		feedback: [
			{ tag: "h2", text: "Bike share, version 2" },
			{ tag: "p", text: "Only Team Wheelie can read this." },
			{ tag: "h3", text: "Stakeholders" },
			{ tag: "span", kind: "outcome", code: "NOT_MET", text: "Not met" },
			{
				tag: "p",
				text: "Riders want a nearby bike. The repair crew needs a safe place to collect it.",
			},
			{ tag: "h4", text: "Cited in the work" },
			{ tag: "small", text: "Sticky note: Find a bike" },
			{ tag: "button", text: "Show in file", nodes: ["1:2"] },
			{ tag: "span", kind: "severity", code: "MINOR", text: "Minor" },
			{
				tag: "aside",
				text: "Show how a parked bike affects someone walking past with a stroller.",
			},
			{ tag: "h3", text: "Change over time" },
			{ tag: "span", kind: "outcome", code: "MET", text: "Met" },
			{ tag: "p", text: "You follow the rider from pickup to return." },
		],
	};
	const messages = {
		connect: "",
		design: "",
		empty: "",
		ready: "",
		versions: "",
		relaunch: "",
		marked: "",
		cell: "",
		feedback: "",
		found: "",
		badges: "",
		running: "",
		heldBack: "",
		failed: "",
		waiting: "Reading the review…",
		error: "We could not read the review just now. We will try again.",
	};
	reviewRenderer(
		root,
		show,
	)({
		visible: state !== "connect" && state !== "design",
		teams: [{ value: "bike", label: "Team Wheelie (Studio)" }],
		team: "bike",
		targets: [
			// A team with earlier work: the member chooses before Get feedback sends anything.
			...(state === "versions" ? [{ value: "", label: "Choose where the work goes" }] : []),
			{ value: "new", label: "New work" },
			...(state === "versions"
				? [{ value: "8", label: "New version of Bike share (version 3, 18 Dec 2026, 09:12)" }]
				: []),
		],
		target: state === "versions" ? "" : "new",
		destination: `Get feedback sends this preview to Team Wheelie. Only current members of the team can see it.${
			state === "versions" ? " Choose where the work goes first." : ""
		}`,
		canSubmit: ["ready", "relaunch", "cell"].includes(state),
		locked: false,
		message: messages[state],
		retry: false,
		latest: false,
		// A closed review does not reopen, so the panel offers no Check again for it.
		checkAgain: ["feedback", "found", "waiting", "error", "badges", "running"].includes(state),
		announcement: "",
		result: results[state] ?? sampleLines(state),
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
export const Loading = meta.story({ render: () => panel("waiting") });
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
		drawReview(root, "waiting");
		await expect(root.activeElement).toBe(root.getElementById("review-back"));
		drawReview(root, "feedback");
		await expect(root.activeElement).toBe(root.getElementById("review-back"));
		drawReview(root, "ready");
		await expect(root.getElementById("review-target-field")).not.toBeVisible();
		// No selected item carries the relaunch button here.
		await expect(root.getElementById("relaunch")).not.toBeVisible();
	},
});
/** The team holds earlier work, so the member chooses between new work and a new version of it before sending. */
export const Versions = meta.story({
	render: () => panel("versions"),
	play: async ({ canvas }) => {
		const frame = canvas.getByTitle("FigJam panel");
		if (!(frame instanceof HTMLIFrameElement)) {
			throw new TypeError("Expected the panel frame");
		}
		const field = await waitFor(() => {
			const element = frame.contentDocument?.getElementById("review-target-field");
			if (!element) {
				throw new Error("Waiting for the panel");
			}
			return element;
		});
		await expect(field).toBeVisible();
		await expect(field).toHaveTextContent("Save the selection as");
		const root = field.ownerDocument;
		await expect(root.querySelector("#review-target")).toHaveValue("");
		await expect(root.getElementById("review-submit")).toHaveAttribute("disabled");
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
export const Feedback = meta.story({ render: () => panel("feedback") });
export const ShowInFile = meta.story({
	render: () => panel("feedback"),
	play: async ({ canvas, userEvent }) => {
		const frame = canvas.getByTitle("FigJam panel");
		const root = await waitFor(() => {
			if (
				!(frame instanceof HTMLIFrameElement) ||
				!frame.contentDocument?.querySelector("article button")
			) {
				throw new Error("Waiting for the review");
			}
			return frame.contentDocument;
		});
		let reply: ReportShow | undefined;
		drawReview(root, "feedback", (_nodes, report) => {
			reply = report;
		});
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
		const frame = canvas.getByTitle("FigJam panel");
		const result = await waitFor(() => {
			const element =
				frame instanceof HTMLIFrameElement
					? frame.contentDocument?.getElementById("review-result")
					: null;
			if (!element) {
				throw new Error("Waiting for the review");
			}
			return element;
		});
		await expect(result).toBeVisible();
		await expect(result).toHaveTextContent(
			"did not finish this review, or it held back what it found",
		);
		await expect(result).not.toHaveTextContent("no observations yet");
		await expect(result.ownerDocument.getElementById("review-check")).not.toBeVisible();
	},
});
export const ReviewFailed = meta.story({ render: () => panel("failed") });
export const DarkFeedback = meta.story({ render: () => panel("feedback", true) });
/**
 * The item's **Hephaestus feedback** button opened the panel, and Hephaestus found a review that the member may read.
 * The heading names the reviewed work and when it was asked for, not the selected item: the node can be one of
 * another file with the same id.
 */
export const FoundByButton = meta.story({
	render: () => panel("found"),
	play: async ({ canvas }) => {
		const frame = canvas.getByTitle("FigJam panel");
		const heading = await waitFor(() => {
			const element =
				frame instanceof HTMLIFrameElement
					? frame.contentDocument?.querySelector("#review-result h2")
					: undefined;
			if (!element) {
				throw new Error("Waiting for the review");
			}
			return element;
		});
		await expect(heading).toHaveTextContent("Latest review of Bike share, 18 Dec 2026, 09:12");
		await expect(heading).not.toHaveTextContent("version");
	},
});
export const BadgeTones = meta.story({
	render: () => (
		<div className="flex flex-wrap justify-center gap-4">
			{panel("badges")}
			{panel("badges", true)}
		</div>
	),
});
