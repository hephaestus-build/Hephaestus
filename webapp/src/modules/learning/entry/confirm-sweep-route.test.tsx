import { describe, vi } from "vitest";

import { sweepEach } from "@/test/confirm-sweep";
import {
	accountHandlers,
	instanceHandlers,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { LEARNING_CATALOG_ROUTES, LEARNING_ROUTES } from "@/test/confirm-sweep-routes";

import { catalogReads, learningReads } from "./learning-server-fixture";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});
vi.mock("@/components/ui/tooltip", async () => {
	const { sweptTooltip } = await import("@/test/confirm-sweep");
	return sweptTooltip();
});

describe("the confirm sweep over Learning", () => {
	sweepEach(LEARNING_ROUTES, () => [...learningReads, ...accountHandlers, ...workspaceHandlers()]);
});

describe("the confirm sweep over the catalog of Learning", () => {
	sweepEach(LEARNING_CATALOG_ROUTES, () => [
		...catalogReads,
		...accountHandlers,
		...instanceHandlers,
	]);
});
