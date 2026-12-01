import { act, render, screen } from "@testing-library/react";
import { Button } from "@ui-sdk/react/button";
import { Input } from "@ui-sdk/react/input";
import { afterEach, describe, expect, it, vi } from "vitest";

import { server } from "@/mocks/server";

import { installModelContext, liveTools } from "@/test/model-context";
import { type BrowserToolsOptions, registerBrowserTools } from "./browser-tools";

afterEach(() => {
	delete document.modelContext;
});

const PAGES = [
	{ id: "activity", label: "Activity" },
	{ id: "user-settings", label: "User settings" },
];

function options(overrides: Partial<BrowserToolsOptions> = {}): BrowserToolsOptions {
	return {
		pages: PAGES,
		openPage: vi.fn<(id: string) => boolean>(() => true),
		signal: new AbortController().signal,
		...overrides,
	};
}

/** Every request that MSW sees while `run` runs, also one that a handler would answer. */
async function requestsDuring(run: () => Promise<unknown>): Promise<string[]> {
	const requests: string[] = [];
	const record = ({ request }: { request: Request }) => {
		requests.push(`${request.method} ${request.url}`);
	};
	server.events.on("request:start", record);
	try {
		await run();
	} finally {
		server.events.removeListener("request:start", record);
	}
	return requests;
}

describe("registerBrowserTools", () => {
	it("registers nothing in a browser without WebMCP", async () => {
		await registerBrowserTools(options());
		expect(document.modelContext).toBeUndefined();
	});

	it("registers the page tools and open_page, and no tool that reads data", async () => {
		const registered = installModelContext();
		await registerBrowserTools(options());
		expect(new Set(registered.map((tool) => tool.name))).toStrictEqual(
			new Set(["snapshot", "query", "act", "open_page"]),
		);
		for (const tool of registered) {
			expect(tool.annotations?.untrustedContentHint).toBe(true);
		}
	});

	it("takes no workspace argument in any tool", async () => {
		const registered = installModelContext();
		await registerBrowserTools(options());
		for (const tool of registered) {
			expect(JSON.stringify(tool.inputSchema)).not.toMatch(/workspace/iu);
		}
	});

	it("unregisters every tool at once when the signal aborts", async () => {
		const registered = installModelContext();
		const controller = new AbortController();
		await registerBrowserTools(options({ signal: controller.signal }));
		expect(liveTools(registered)).toHaveLength(4);
		controller.abort();
		expect(liveTools(registered)).toStrictEqual([]);
	});

	it("registers nothing when the grant ends while the bridge loads", async () => {
		const registered = installModelContext();
		const controller = new AbortController();
		const registering = registerBrowserTools(options({ signal: controller.signal }));
		controller.abort();
		await registering;
		expect(liveTools(registered)).toStrictEqual([]);
	});
});

describe("open_page", () => {
	it("opens a listed page by its id and sends no request", async () => {
		const registered = installModelContext();
		const openPage = vi.fn<(id: string) => boolean>(() => true);
		await registerBrowserTools(options({ openPage }));
		const openTool = registered.find((tool) => tool.name === "open_page");

		let result: unknown;
		const requests = await requestsDuring(async () => {
			result = openTool?.execute({ page: "activity" });
		});
		expect(result).toStrictEqual({ ok: true, opened: "Activity" });
		expect(openPage).toHaveBeenCalledExactlyOnceWith("activity");
		expect(requests).toStrictEqual([]);
	});

	it("lists only the ids and labels that it was given", async () => {
		const registered = installModelContext();
		await registerBrowserTools(options());
		const openTool = registered.find((tool) => tool.name === "open_page");
		expect(openTool?.inputSchema).toMatchObject({
			properties: {
				page: {
					enum: ["activity", "user-settings"],
					description: "activity: Activity; user-settings: User settings",
				},
			},
			additionalProperties: false,
		});
	});

	it("refuses a page that is not in its list", async () => {
		const registered = installModelContext();
		const openPage = vi.fn<(id: string) => boolean>(() => true);
		await registerBrowserTools(options({ openPage }));
		const openTool = registered.find((tool) => tool.name === "open_page");

		expect(openTool?.execute({ page: "practice-profile" })).toMatchObject({ ok: false });
		expect(openTool?.execute("activity")).toMatchObject({ ok: false });
		expect(openTool?.execute(undefined)).toMatchObject({ ok: false });
		expect(openPage).not.toHaveBeenCalled();
	});
});

describe("open_page after the list changed", () => {
	it("says so when the page is no longer offered, instead of reporting an open", async () => {
		const registered = installModelContext();
		await registerBrowserTools(options({ openPage: () => false }));
		const openTool = registered.find((tool) => tool.name === "open_page");

		expect(openTool?.execute({ page: "activity" })).toMatchObject({ ok: false });
	});
});

describe("snapshot, query and act through the browser's tools", () => {
	it("send no request", async () => {
		const registered = installModelContext();
		render(<Input aria-label="Note" />);
		await registerBrowserTools(options());
		const tool = (name: string) => registered.find((each) => each.name === name);

		const requests = await requestsDuring(async () => {
			await tool("snapshot")?.execute({});
			await tool("query")?.execute({ closed: true });
			await act(async () =>
				tool("act")?.execute({ steps: [{ ref: "Note", action: "setValue", args: ["Draft"] }] }),
			);
		});
		expect(requests).toStrictEqual([]);
	});

	it("change a value, never press, and leave a marked control to the person", async () => {
		const registered = installModelContext();
		const save = vi.fn<() => void>();
		const send = vi.fn<() => void>();
		render(
			<>
				<Input aria-label="Note" />
				<Button onClick={save}>Save</Button>
				<Button data-agent-confirm="Sends the note to your team" onClick={send}>
					Send
				</Button>
			</>,
		);
		await registerBrowserTools(options());
		const actTool = registered.find((tool) => tool.name === "act");

		// The value change renders the input again, so it runs inside React's act.
		const filled = await act(async () =>
			actTool?.execute({ steps: [{ ref: "Note", action: "setValue", args: ["Check the route"] }] }),
		);
		expect(filled).toMatchObject({ ok: true });
		expect(screen.getByRole<HTMLInputElement>("textbox", { name: "Note" }).value).toBe(
			"Check the route",
		);

		await expect(
			actTool?.execute({ steps: [{ ref: "Save", action: "press" }] }),
		).resolves.toMatchObject({ ok: false });
		await expect(
			actTool?.execute({ steps: [{ ref: "Send", action: "press" }] }),
		).resolves.toMatchObject({ ok: false });
		expect(save).not.toHaveBeenCalled();
		expect(send).not.toHaveBeenCalled();
	});
});
