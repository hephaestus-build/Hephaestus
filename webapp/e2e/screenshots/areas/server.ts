import { HttpResponse, http } from "msw";

import type { WorkspaceMembership } from "@/api/types.gen";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import {
	orbitDetails,
	pilotServer,
	pilotWorkspaces,
	serverHealth,
	silentModeOff,
} from "@/stories/server-fixtures";

export function handlers(_role: WorkspaceMembership["role"], instanceAdmin: boolean) {
	if (!instanceAdmin) {
		return [];
	}
	return [
		http.get("*/admin/overview", () => HttpResponse.json(pilotServer)),
		http.get("*/admin/workspaces/health", () => HttpResponse.json(serverHealth)),
		http.get("*/admin/workspaces", () => HttpResponse.json(pilotWorkspaces)),
		http.get("*/admin/workspaces/1", () => HttpResponse.json(orbitDetails)),
		http.get("*/admin/workspaces/1/usage", () => HttpResponse.json(usageReport("2026-10"))),
		http.get("*/admin/config-audit", () => HttpResponse.json({ content: [] })),
		http.get("*/admin/config-audit/count", () => HttpResponse.json({ total: 0 })),
		http.get("*/admin/settings/silent-mode", () => HttpResponse.json(silentModeOff)),
		http.get("*/admin/restore-barrier", () =>
			HttpResponse.json({
				state: "NONE",
				sends: { content: [] },
				counts: [],
				someNotListed: false,
			}),
		),
		http.get("*/admin/research-disclosures/availability", () => HttpResponse.json(false)),
		http.get("*/admin/github-installations", () => HttpResponse.json([])),
	];
}
