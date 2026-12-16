import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import mark from "@/brand/hephaestus-mark.svg?inline";

import {
	byId,
	reviewRenderer,
	showHeaders,
	showSamples,
	// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin has no React entry.
} from "../../../../figma-plugin/src/review-view";
// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin owns the panel template and its renderer.
import template from "../../../../figma-plugin/src/ui.html?raw";

const meta = preview.meta({ parameters: { layout: "centered" } });

type State = "connect" | "ready" | "empty" | "waiting" | "error" | "feedback";

/** Render the plugin document without starting its Figma bridge or its sign-in flow. */
function panel(state: State, dark = false) {
	const root = new DOMParser().parseFromString(
		template.replace("hephaestus-mark.svg", mark),
		"text/html",
	);
	root.querySelector("script")?.remove();
	if (dark) {
		root.documentElement.className = "figma-dark";
		root.documentElement.style.cssText =
			"--figma-color-bg:#2c2c2c;--figma-color-text:#fff;--figma-color-text-secondary:#ccc;--figma-color-border:#515151;--figma-color-bg-secondary:#383838;--figma-color-bg-brand-tertiary:#213e55";
	}
	const action = byId("session-action", HTMLButtonElement, root);
	action.hidden = false;
	if (state !== "connect") {
		action.textContent = "Sign out";
		byId("session-status", HTMLElement, root).textContent = "Connected to Hephaestus";
	}
	if (state === "ready") {
		byId("preview", HTMLElement, root).hidden = false;
		byId("preview-heading", HTMLElement, root).textContent = "Bike share · 6 columns · 3 notes";
		byId("preview-status", HTMLElement, root).textContent = "32 items included.";
		showSamples(root, ["Find a bike", "Ride to work", "Report a fault"]);
		showHeaders(root, [{ included: true, headers: { row: true, column: true } }]);
	}
	if (state === "empty") {
		byId("selection", HTMLElement, root).textContent = "Select the work you want feedback on.";
	}
	drawReview(root, state);
	return (
		<iframe
			title="FigJam panel"
			sandbox="allow-same-origin"
			width="400"
			height="520"
			srcDoc={root.documentElement.outerHTML}
		/>
	);
}

function drawReview(root: Document, state: State) {
	const messages = {
		connect: "",
		empty: "",
		ready: "",
		feedback: "",
		waiting: "Reading the review…",
		error: "We could not read the review just now. We will try again.",
	};
	reviewRenderer(root)({
		visible: state !== "connect",
		teams: [{ value: "bike", label: "Team Wheelie (Studio)" }],
		team: "bike",
		targets: [{ value: "new", label: "New work" }],
		target: "new",
		destination: "Only current members of Team Wheelie can see this copy.",
		canSubmit: state === "ready",
		locked: false,
		message: messages[state],
		retry: false,
		latest: false,
		checkAgain: ["feedback", "waiting", "error"].includes(state),
		announcement: "",
		result:
			state === "feedback"
				? [
						{ tag: "h2", text: "Bike share, version 2" },
						{ tag: "p", text: "Only Team Wheelie can read this." },
						{ tag: "h3", text: "Stakeholders" },
						{ tag: "span", text: "Not met" },
						{
							tag: "p",
							text: "Riders want a nearby bike. The repair crew needs a safe place to collect it.",
						},
						{ tag: "h4", text: "Cited in the work" },
						{ tag: "small", text: "Sticky note: Find a bike" },
						{ tag: "span", text: "Minor" },
						{
							tag: "aside",
							text: "Show how a parked bike affects someone walking past with a stroller.",
						},
						{ tag: "h3", text: "Change over time" },
						{ tag: "span", text: "Met" },
						{ tag: "p", text: "You follow the rider from pickup to return." },
					]
				: [],
	});
}

export const Connect = meta.story({ render: () => panel("connect") });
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
	},
});
export const Feedback = meta.story({ render: () => panel("feedback") });
export const DarkFeedback = meta.story({ render: () => panel("feedback", true) });
