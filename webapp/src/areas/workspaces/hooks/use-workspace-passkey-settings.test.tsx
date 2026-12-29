import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, assert, expect, it } from "vitest";

import { ownMembership } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { useWorkspacePasskeySettings } from "./use-workspace-passkey-settings";

const membership = ownMembership("OWNER");

function setup(outsideMembership = false) {
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	function Wrapper({ children }: { children: ReactNode }) {
		return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
	}
	return renderHook(
		() => useWorkspacePasskeySettings({ workspaceSlug: "acme", outsideMembership }),
		{
			wrapper: Wrapper,
		},
	);
}

describe("useWorkspacePasskeySettings", () => {
	it("shows a verified nonmember admin the policy without requesting a membership", async () => {
		let requests = 0;
		server.use(
			http.get("*/workspaces/acme/passkey-policy", () =>
				HttpResponse.json({ assuranceEnforced: true, required: true, instanceRequired: false }),
			),
			http.get("*/workspaces/acme/members/me", () => {
				requests += 1;
				return new HttpResponse(null, { status: 404 });
			}),
		);
		const { result } = setup(true);
		await waitFor(() =>
			expect(result.current.state).toMatchObject({ status: "ready", owner: false, required: true }),
		);
		expect(requests).toBe(0);
	});
	it("reports an unverifiable membership and retries both requests", async () => {
		let policyRequests = 0;
		let membershipRequests = 0;
		server.use(
			http.get("*/workspaces/acme/passkey-policy", () => {
				policyRequests += 1;
				return HttpResponse.json({
					assuranceEnforced: true,
					required: false,
					instanceRequired: false,
				});
			}),
			http.get(
				"*/workspaces/acme/members/me",
				() => {
					membershipRequests += 1;
					return HttpResponse.json(
						{ status: 403, detail: "Could not verify membership." },
						{ status: 403 },
					);
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/members/me", () => {
				membershipRequests += 1;
				return HttpResponse.json(membership);
			}),
		);
		const { result } = setup();
		await waitFor(() =>
			expect(result.current.state).toMatchObject({
				status: "error",
				error: { detail: "Could not verify membership." },
			}),
		);
		const { state } = result.current;
		assert(state.status === "error");
		act(() => state.onRetry());
		await waitFor(() =>
			expect(result.current.state).toMatchObject({ status: "ready", owner: true }),
		);
		expect(policyRequests).toBe(2);
		expect(membershipRequests).toBe(2);
	});

	it("sends the workspace policy choice and reloads the server policy", async () => {
		let required = false;
		server.use(
			http.get("*/workspaces/acme/passkey-policy", () =>
				HttpResponse.json({ assuranceEnforced: true, required, instanceRequired: false }),
			),
			http.get("*/workspaces/acme/members/me", () => HttpResponse.json(membership)),
			http.patch("*/workspaces/acme/passkey-policy", async ({ request }) => {
				await expect(request.json()).resolves.toStrictEqual({ required: true });
				required = true;
				return HttpResponse.json({ assuranceEnforced: true, required, instanceRequired: false });
			}),
		);
		const { result } = setup();
		await waitFor(() =>
			expect(result.current.state).toMatchObject({ status: "ready", owner: true }),
		);
		act(() => result.current.onChange(true));
		await waitFor(() =>
			expect(result.current.state).toMatchObject({ status: "ready", required: true }),
		);
		expect(result.current.pending).toBe(false);
	});
});
