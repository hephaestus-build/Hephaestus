import { describe, vi } from "vitest";

import { sweepEach } from "@/test/confirm-sweep";
import { accountHandlers, instanceHandlers } from "@/test/confirm-sweep-fixtures";
import { INSTANCE_ROUTES } from "@/test/confirm-sweep-routes";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});

describe("the confirm sweep over instance administration", () => {
	sweepEach(INSTANCE_ROUTES, () => [...accountHandlers, ...instanceHandlers]);
});
