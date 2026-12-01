import { allowPageStep } from "./allow";
import { pageBridge } from "./bridge";
import type { ModelContextTool } from "./model-context";

/**
 * A page that `open_page` can open. Its id and label are the fixed ones of the command list, never
 * text from data (ADR 0170 decision 7).
 */
export interface PageToOpen {
	id: string;
	label: string;
}

export interface BrowserToolsOptions {
	/** The pages of the current workspace and the person's own settings, without the deny list. */
	pages: readonly PageToOpen[];
	/** Navigates to the page with this id, as a click on its link does. False when it no longer can. */
	openPage: (id: string) => boolean;
	/** Aborting it unregisters every tool, also one whose registration is still on its way. */
	signal: AbortSignal;
}

function openPageTool(
	pages: readonly PageToOpen[],
	openPage: (id: string) => boolean,
): ModelContextTool {
	return {
		name: "open_page",
		description:
			"Opens a Hephaestus page for the person. Pass one page id from the list. Read the page with `snapshot` after it opens. Some pages record a read when they open, such as Practice profile and Ask Hephaestus. They are not in the list, so give the person their link.",
		inputSchema: {
			type: "object",
			properties: {
				page: {
					type: "string",
					enum: pages.map((page) => page.id),
					description: pages.map((page) => `${page.id}: ${page.label}`).join("; "),
				},
			},
			required: ["page"],
			additionalProperties: false,
		},
		// Opening a page writes nothing, but the page it opens shows text that people wrote.
		annotations: { untrustedContentHint: true },
		execute: (input) => {
			const id =
				typeof input === "object" && input !== null && "page" in input ? input.page : undefined;
			const page = pages.find((candidate) => candidate.id === id);
			if (page === undefined) {
				return { ok: false, error: "No such page. Use one of the listed page ids." };
			}
			if (!openPage(page.id)) {
				return {
					ok: false,
					error: "This page is no longer offered here. Ask for the page list again.",
				};
			}
			return { ok: true, opened: page.label };
		},
	};
}

/**
 * Registers the page tools for the assistant built into this browser (ADR 0170 decision 7): UI SDK's
 * `snapshot`, `query` and `act` through the one `allow`, and `open_page`. The caller decides the flag,
 * the grant and the AI choice. No tool takes a workspace argument, and no tool sends a request.
 */
export async function registerBrowserTools({
	pages,
	openPage,
	signal,
}: BrowserToolsOptions): Promise<void> {
	const context = document.modelContext;
	if (typeof context?.registerTool !== "function") {
		return;
	}
	const { agent, registerTools } = await pageBridge();
	if (signal.aborted) {
		return;
	}
	signal.addEventListener("abort", registerTools(agent, { allow: allowPageStep }), { once: true });
	context.registerTool(openPageTool(pages, openPage), { signal }).catch(() => {
		// The browser refused the tool, or the grant ended first. Either way, nothing is registered.
	});
}
