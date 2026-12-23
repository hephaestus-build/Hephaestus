import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { REPORT_HOST_TAG } from "~/content/anchors";
import { renderReport } from "~/content/report-host";
import { required } from "~/testing/required";
import reportCss from "~/content/report.css?inline";

/** Mount the content script's report box without loading an extension page or contacting a provider. */
function InjectedShadowRoot({ provider }: { provider: "github" | "gitlab" }) {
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
				page.replaceChildren(report);
			}}
		/>
	);
}

const meta = preview.meta({ component: InjectedShadowRoot });

function mounted(canvas: HTMLElement) {
	const report = required(canvas.querySelector(REPORT_HOST_TAG));
	const shadow = required(report.shadowRoot);
	return {
		page: required(report.parentElement),
		box: required(shadow.querySelector(".report")),
		css: required(shadow.querySelector("style")).textContent,
	};
}

/** The report follows the page when GitHub changes its corner radius after it mounts. */
export const GitHubTokens = meta.story({
	args: { provider: "github" },
	play: async ({ canvasElement }) => {
		const { page, box } = mounted(canvasElement);
		page.style.setProperty("--borderRadius-medium", "11px");
		await expect(getComputedStyle(box).borderTopLeftRadius).toBe("11px");
		page.style.removeProperty("--borderRadius-medium");
		await expect(getComputedStyle(box).borderTopLeftRadius).toBe("6px");
	},
});

/** GitLab's report takes its large radius. It needs no registered property. */
export const GitLabTokens = meta.story({
	args: { provider: "gitlab" },
	play: async ({ canvasElement }) => {
		const { page, box, css } = mounted(canvasElement);
		page.style.setProperty("--gl-border-radius-lg", "13px");
		await expect(getComputedStyle(box).borderTopLeftRadius).toBe("13px");
		await expect(css).not.toMatch(/@property|--tw-/u);
	},
});
