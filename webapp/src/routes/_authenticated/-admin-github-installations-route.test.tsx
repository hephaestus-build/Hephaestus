import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type {
	GitHubInstallation,
	InstanceSettings,
	WorkspacePropertiesCreationPolicy,
	WorkspaceProviders,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/github-installations"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

vi.mock(import("@/lib/toast"), async (importOriginal) => {
	const actual = await importOriginal();
	return {
		...actual,
		toast: {
			...actual.toast,
			success: vi.fn(),
			error: vi.fn(),
			warning: vi.fn(),
			info: vi.fn(),
		},
	};
});

const pending: Wire<GitHubInstallation> = {
	installationId: 101,
	accountLogin: "octo-org",
	accountType: "ORGANIZATION",
	status: "PENDING",
	waitsFor: "APPROVAL",
	joinsWorkspace: false,
	receivedAt: "2026-11-01T00:00:00Z",
};

const declined: Wire<GitHubInstallation> = {
	installationId: 102,
	accountLogin: "mona",
	accountType: "USER",
	status: "DECLINED",
	joinsWorkspace: false,
	receivedAt: "2026-11-01T00:00:00Z",
	decidedAt: "2026-11-02T00:00:00Z",
};

/** Serves the installation list and records each decision that the page sends. */
function serveInstallations(
	rows: Wire<GitHubInstallation>[],
	creationPolicy: WorkspacePropertiesCreationPolicy = "ADMIN_ONLY",
) {
	const served = { rows, decisions: [] as string[], refuse: undefined as number | undefined };
	server.use(
		// The admin layout reads the instance settings; a healthy answer keeps its own alert away.
		http.get("*/admin/settings", () =>
			HttpResponse.json({ etag: "1", silentModeEngaged: false } satisfies InstanceSettings),
		),
		http.get("*/workspaces/providers", () =>
			HttpResponse.json({ available: [], creationPolicy } satisfies WorkspaceProviders),
		),
		http.get("*/admin/github-installations", () => HttpResponse.json(served.rows)),
		http.post("*/admin/github-installations/:id/:decision", ({ params }) => {
			served.decisions.push(`${String(params.decision)} ${String(params.id)}`);
			if (served.refuse !== undefined) {
				return HttpResponse.json(
					{
						status: served.refuse,
						title: "Conflict",
						detail: "GitHub no longer has this installation. It was uninstalled.",
					},
					{ status: served.refuse },
				);
			}
			const id = Number(params.id);
			const row = served.rows.find((candidate) => candidate.installationId === id);
			if (row === undefined) {
				return HttpResponse.json({ status: 404 }, { status: 404 });
			}
			const { waitsFor: _waitsFor, ...rest } = row;
			const decided: Wire<GitHubInstallation> =
				params.decision === "adopt"
					? {
							...rest,
							joinsWorkspace: false,
							status: "ADOPTED",
							decidedAt: "2026-11-03T00:00:00Z",
							workspaceSlug: row.accountLogin,
						}
					: { ...rest, status: "DECLINED", decidedAt: "2026-11-03T00:00:00Z" };
			served.rows = served.rows.map((candidate) =>
				candidate.installationId === id ? decided : candidate,
			);
			return HttpResponse.json(decided);
		}),
	);
	return served;
}

describe("instance GitHub installations route", () => {
	it("adopts a waiting installation and lists it with its workspace", async () => {
		const served = serveInstallations([pending, declined]);
		renderRouteAt("/admin/github-installations");
		const adopt = await screen.findByRole(
			"button",
			{ name: "Adopt the installation on octo-org" },
			ROUTE_RENDER_WAIT,
		);

		await userEvent.setup().click(adopt);

		await screen.findByRole("link", { name: "Open workspace for octo-org" });
		expect(served.decisions).toStrictEqual(["adopt 101"]);
		expect(toast.success).toHaveBeenCalledWith("Adopted the installation on octo-org");
	});

	it("declines a waiting installation and keeps it adoptable", async () => {
		const served = serveInstallations([pending]);
		renderRouteAt("/admin/github-installations");
		const decline = await screen.findByRole(
			"button",
			{ name: "Decline the installation on octo-org" },
			ROUTE_RENDER_WAIT,
		);

		await userEvent.setup().click(decline);

		await waitFor(() =>
			expect(
				screen.queryByRole("button", { name: "Decline the installation on octo-org" }),
			).toBeNull(),
		);
		expect(served.decisions).toStrictEqual(["decline 101"]);
		expect(
			screen.getByRole("button", { name: "Adopt the installation on octo-org" }),
		).toHaveProperty("disabled", false);
	});

	it("says why an adoption was refused and keeps the installation waiting", async () => {
		const served = serveInstallations([pending]);
		served.refuse = 409;
		renderRouteAt("/admin/github-installations");
		const adopt = await screen.findByRole(
			"button",
			{ name: "Adopt the installation on octo-org" },
			ROUTE_RENDER_WAIT,
		);

		await userEvent.setup().click(adopt);

		await waitFor(() =>
			expect(toast.error).toHaveBeenCalledWith(
				"GitHub no longer has this installation. It was uninstalled.",
			),
		);
		expect(served.decisions).toStrictEqual(["adopt 101"]);
		screen.getByText("Waiting for approval");
	});

	it("does not ask for an approval when everyone may create workspaces", async () => {
		serveInstallations([{ ...pending, waitsFor: "CONNECTION" }], "SELF_SERVICE");
		renderRouteAt("/admin/github-installations");

		await screen.findByText("Waiting for a connection", undefined, ROUTE_RENDER_WAIT);

		expect(screen.queryByText("Waiting for approval")).toBeNull();
		screen.getByText(/waits here for about 20 minutes/u);
	});

	it("tells an installation that reopens a workspace from one that needs an approval", async () => {
		serveInstallations([
			pending,
			{
				...pending,
				installationId: 103,
				accountLogin: "hubot",
				waitsFor: "CONNECTION",
				joinsWorkspace: true,
			},
		]);
		renderRouteAt("/admin/github-installations");

		const reopening = await screen.findByRole("row", { name: /hubot/u }, ROUTE_RENDER_WAIT);
		within(reopening).getByText("Waiting for a connection");
		within(reopening).getByText("Already has a workspace");
		const asking = screen.getByRole("row", { name: /octo-org/u });
		within(asking).getByText("Waiting for approval");
		expect(within(asking).queryByText("Already has a workspace")).toBeNull();
		// True for both: only an adoption that creates a workspace makes the admin its owner.
		await screen.findByText(/no second one, and the owners of that workspace stay the same/u);
	});
});
