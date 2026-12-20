import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { INSPECT_TAG, REPORT_HOST_TAG } from "~/content/anchors";
import { createInspectButton } from "~/content/inspect-button";
import { renderReport } from "~/content/report-host";
import { parseWorkPage } from "~/shared/work-url";
import { required } from "~/testing/required";
import reportCss from "~/content/report.css?inline";

/** Mount the content script's controls without loading an extension page or contacting a provider. */
function InjectedShadowRoot({ provider }: { provider: "github" | "gitlab" }) {
	const work = required(
		parseWorkPage(
			provider === "github"
				? "https://github.com/team/project/pull/7"
				: "https://gitlab.com/team/project/-/merge_requests/7",
		),
	);
	return (
		<div
			ref={(page) => {
				if (!page) {
					return;
				}
				const report = document.createElement(REPORT_HOST_TAG);
				report.dataset.provider = provider;
				const shadow = report.attachShadow({ mode: "open" });
				const style = document.createElement("style");
				style.textContent = reportCss;
				const container = document.createElement("div");
				shadow.append(style, container);
				renderReport(container, "about:blank");
				page.replaceChildren(createInspectButton(work, provider, fn()), report);
			}}
		/>
	);
}

const meta = preview.meta({ component: InjectedShadowRoot });

function controls(canvas: HTMLElement) {
	const inspect = required(canvas.querySelector(INSPECT_TAG)?.shadowRoot);
	const report = required(canvas.querySelector(REPORT_HOST_TAG)?.shadowRoot);
	return {
		page: required(inspect.host.parentElement),
		button: required(inspect.querySelector("button")),
		box: required(report.querySelector(".report")),
	};
}

/** Both controls follow the page when GitHub changes its corner radius after they mount. */
export const GitHubTokens = meta.story({
	args: { provider: "github" },
	play: async ({ canvasElement }) => {
		const { page, button, box } = controls(canvasElement);
		page.style.setProperty("--borderRadius-medium", "11px");
		await expect(getComputedStyle(button).borderTopLeftRadius).toBe("11px");
		await expect(getComputedStyle(box).borderTopLeftRadius).toBe("11px");
		page.style.removeProperty("--borderRadius-medium");
		await expect(getComputedStyle(button).borderTopLeftRadius).toBe("6px");
		await expect(getComputedStyle(box).borderTopLeftRadius).toBe("6px");
	},
});

/** GitLab gives the button and the report different radii. Neither needs a registered property. */
export const GitLabTokens = meta.story({
	args: { provider: "gitlab" },
	play: async ({ canvasElement }) => {
		const { page, button, box } = controls(canvasElement);
		page.style.setProperty("--gl-border-radius-default", "3px");
		page.style.setProperty("--gl-border-radius-lg", "13px");
		await expect(getComputedStyle(button).borderTopLeftRadius).toBe("3px");
		await expect(getComputedStyle(box).borderTopLeftRadius).toBe("13px");
		for (const tag of [INSPECT_TAG, REPORT_HOST_TAG]) {
			const shadow = required(canvasElement.querySelector(tag)?.shadowRoot);
			const css = required(shadow.querySelector("style")).textContent;
			await expect(css).not.toMatch(/@property|--tw-/u);
		}
	},
});
