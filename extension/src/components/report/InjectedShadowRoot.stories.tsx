import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import tokensCss from "@tumaet/hephaestus-ui/tokens.css?inline";

import { INSPECT_TAG } from "~/content/anchors";
import { createInspectButton } from "~/content/inspect-button";
import { renderReport } from "~/content/report-host";
import type { WorkPage } from "~/shared/work-url";
import { required } from "~/testing/required";
import inspectCss from "~/content/inspect.css?inline";
import reportCss from "~/content/report.css?inline";

/**
 * What the extension puts into a provider's page lives in a shadow root. These stories build it as
 * the content script does and hold two facts about what crosses that boundary.
 */
const WORK: WorkPage = {
	provider: "GITHUB",
	origin: "https://github.com",
	repository: "team/project",
	kind: "PULL_REQUEST",
	number: 7,
	canonicalUrl: "https://github.com/team/project/pull/7",
	view: "overview",
};

/** The report's box as `createShadowRootUi` builds it: its stylesheet, then the content script's DOM. */
function createReportHost(): HTMLElement {
	const host = document.createElement("div");
	const shadow = host.attachShadow({ mode: "open" });
	const style = document.createElement("style");
	style.textContent = reportCss;
	const container = document.createElement("div");
	shadow.append(style, container);
	renderReport(container, "about:blank");
	return host;
}

function InjectedUi() {
	return (
		<div
			className="dark"
			ref={(wrapper) => {
				wrapper?.replaceChildren(createInspectButton(WORK, "github", fn()), createReportHost());
			}}
		/>
	);
}

const meta = preview.meta({ component: InjectedUi });

function shadowOf(host: Element | null | undefined): ShadowRoot {
	return required(host?.shadowRoot ?? undefined, "an open shadow root");
}

const property = (element: Element, name: string) =>
	getComputedStyle(element).getPropertyValue(name);

/** A registered length of 7px, and a probe that is 3px wide where the registration does not count. */
const registration = (name: string) =>
	`@property ${name} { syntax: "<length>"; inherits: false; initial-value: 7px; }
	 .probe { display: block; width: var(${name}, 3px); }`;

function probeWidth(css: string, root: Node & ParentNode): string {
	const style = document.createElement("style");
	style.textContent = css;
	const probe = document.createElement("span");
	probe.className = "probe";
	root.append(style, probe);
	const { width } = getComputedStyle(probe);
	style.remove();
	probe.remove();
	return width;
}

/**
 * Custom properties inherit into the shadow tree from the host's ancestors. A provider's page
 * declares none of ours, and `:root` in a shadow stylesheet matches nothing: there, a shadow tree
 * takes the shared tokens only through their `.light` and `.dark` classes.
 */
export const TokensReachTheShadowRoot = meta.story({
	play: async ({ canvasElement }) => {
		const host = required(canvasElement.querySelector(INSPECT_TAG) ?? undefined, "the control");
		const button = required(shadowOf(host).querySelector("button") ?? undefined, "its button");
		const wrapper = required(host.parentElement ?? undefined, "the wrapper");
		await expect(property(button, "--highlight")).not.toBe("");
		await expect(property(button, "--highlight")).toBe(property(wrapper, "--highlight"));
		// The nearest ancestor decides: the wrapper is dark on a light page.
		await expect(property(button, "--highlight")).not.toBe(
			property(document.documentElement, "--highlight"),
		);

		// A page without our tokens, as a provider's is.
		const frame = document.createElement("iframe");
		canvasElement.append(frame);
		const page = required(frame.contentDocument ?? undefined, "the frame's document");
		const pageHost = page.createElement("div");
		page.body.append(pageHost);
		const shadow = pageHost.attachShadow({ mode: "open" });
		const style = page.createElement("style");
		style.textContent = tokensCss;
		const bare = page.createElement("div");
		const light = page.createElement("div");
		light.className = "light";
		const dark = page.createElement("div");
		dark.className = "dark";
		shadow.append(style, bare, light, dark);
		await expect(property(bare, "--highlight")).toBe("");
		await expect(property(light, "--highlight")).not.toBe("");
		await expect(property(dark, "--highlight")).not.toBe(property(light, "--highlight"));
		frame.remove();
	},
});

/**
 * Chromium ignores `@property` in a shadow stylesheet, so a Tailwind utility that depends on a
 * registered initial value has none there. Nothing the content script injects depends on one.
 */
export const NoInjectedStyleNeedsAPropertyRegistration = meta.story({
	play: async ({ canvasElement }) => {
		const shadowHost = document.createElement("div");
		canvasElement.append(shadowHost);
		const shadow = shadowHost.attachShadow({ mode: "open" });
		// The control: the same rules register in the document.
		await expect(probeWidth(registration("--probe-in-document"), canvasElement)).toBe("7px");
		await expect(probeWidth(registration("--probe-in-shadow"), shadow)).toBe("3px");
		shadowHost.remove();

		const hosts = [...canvasElement.querySelectorAll(`${INSPECT_TAG}, .dark > div`)];
		await expect(hosts).toHaveLength(2);
		for (const [host, css] of [
			[hosts[0], inspectCss],
			[hosts[1], reportCss],
		] as const) {
			// No Tailwind output and no Tailwind source, so no variable that Tailwind registers.
			await expect(css).not.toMatch(/--tw-|@property|@apply|@tailwind|@import/u);
			const root = shadowOf(host);
			await expect(root.querySelectorAll("style")).toHaveLength(1);
			// Every class in the tree is one its own stylesheet defines, never a utility from elsewhere.
			const classes = [...root.querySelectorAll("[class]")].flatMap((element) => [
				...element.classList,
			]);
			await expect(classes.filter((name) => !css.includes(`.${name}`))).toEqual([]);
		}
	},
});
