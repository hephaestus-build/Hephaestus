import { describe, vi } from "vitest";

import { sweepEach } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { GITLAB_WORKSPACE_ROUTES, WORKSPACE_ADMIN_ROUTES } from "@/test/confirm-sweep-routes";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});
vi.mock("@/components/ui/tooltip", async () => {
	const { sweptTooltip } = await import("@/test/confirm-sweep");
	return sweptTooltip();
});

describe("the confirm sweep over workspace administration", () => {
	sweepEach(WORKSPACE_ADMIN_ROUTES, () => [...accountHandlers, ...workspaceHandlers()]);
});

describe("the confirm sweep over a workspace that follows a GitLab group", () => {
	sweepEach(GITLAB_WORKSPACE_ROUTES, () => [...accountHandlers, ...workspaceHandlers()]);
});
