import { beforeEach, describe, vi } from "vitest";

import { sweepEach } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { RUNTIME_ROUTES } from "@/test/confirm-sweep-routes";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});
vi.mock("@/components/ui/tooltip", async () => {
	const { sweptTooltip } = await import("@/test/confirm-sweep");
	return sweptTooltip();
});

describe("the confirm sweep over workflow runs, workflows and Hephaestus activity", () => {
	beforeEach(() => {
		const range = vi.spyOn(document, "createRange").mockImplementation(() => {
			// jsdom does not measure text. The editor of a workflow needs a fresh range for each selection.
			const selection = new Range();
			return Object.assign(selection, {
				getClientRects: () => [],
				getBoundingClientRect: () => new DOMRect(),
			});
		});
		return () => range.mockRestore();
	});

	sweepEach(RUNTIME_ROUTES, () => [...accountHandlers, ...workspaceHandlers()]);
});
