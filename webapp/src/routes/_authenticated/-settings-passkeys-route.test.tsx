import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/settings/security", "/settings/general"),
	ROUTE_RENDER_WAIT.timeout,
);

/** A browser that can hold passkeys; no test here reaches its prompt. */
class BrowserCredential {
	readonly payload = {};
	static parseCreationOptionsFromJSON(options: unknown) {
		return options;
	}
	static parseRequestOptionsFromJSON(options: unknown) {
		return options;
	}
	toJSON() {
		return this.payload;
	}
}

// Only this one global is replaced and put back: the test setup owns others, such as the event
// source, that a blanket unstub would delete for every later case.
beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/workspaces/providers", () =>
			HttpResponse.json({ available: [], creationPolicy: "SELF_SERVICE" }),
		),
		http.get("*/admin/product-feedback", () =>
			HttpResponse.json({ content: [], page: 0, size: 1, totalElements: 0, totalPages: 0 }),
		),
	);
	const original = Object.getOwnPropertyDescriptor(globalThis, "PublicKeyCredential");
	Object.defineProperty(globalThis, "PublicKeyCredential", {
		configurable: true,
		value: BrowserCredential,
	});
	return () => {
		if (original === undefined) {
			Reflect.deleteProperty(globalThis, "PublicKeyCredential");
		} else {
			Object.defineProperty(globalThis, "PublicKeyCredential", original);
		}
	};
});

/** The server's refusal of a change whose confirmation is no longer recent. */
const confirmationRequired = () =>
	HttpResponse.json(
		{
			status: 403,
			title: "Confirm access with a passkey",
			detail:
				"This action requires passkey verification. Open your passkey settings to confirm access.",
			type: problemType("passkey-required"),
		},
		{ status: 403 },
	);

/**
 * Two passkeys, confirmed recently or not. Starting an enrollment or a removal finds the confirmation
 * aged out, as the server refuses it, and every later read says so.
 */
function servePasskeys(verified: boolean) {
	const account = { verified, enrollmentStarts: 0, registrations: 0, removals: 0 };
	server.use(
		http.get("*/user/passkeys", () =>
			HttpResponse.json({
				assuranceEnforced: true,
				protectionEnabled: true,
				recoveryRequired: false,
				instanceAdminRequired: false,
				workspaceAdminRequired: false,
				verified: account.verified,
				credentials: [
					{ id: "one", label: "Laptop" },
					{ id: "two", label: "Phone" },
				],
			}),
		),
		http.post("*/user/passkeys/registration-options", () => {
			account.enrollmentStarts += 1;
			account.verified = false;
			return confirmationRequired();
		}),
		http.post("*/user/passkeys", () => {
			account.registrations += 1;
			return new HttpResponse(null, { status: 204 });
		}),
		http.delete("*/user/passkeys/:credentialId", () => {
			account.removals += 1;
			account.verified = false;
			return confirmationRequired();
		}),
	);
	return account;
}

/**
 * One passkey, confirmed recently, with personal protection off. The removal either succeeds, after
 * which every read shows no passkey, or is refused because protection was turned on elsewhere.
 */
function serveLastPasskey(answer: "removed" | "refused") {
	const account = { removed: false, protectionEnabled: false, removals: 0 };
	server.use(
		http.get("*/user/passkeys", () =>
			HttpResponse.json({
				assuranceEnforced: true,
				protectionEnabled: account.protectionEnabled,
				recoveryRequired: false,
				instanceAdminRequired: true,
				workspaceAdminRequired: false,
				verified: !account.removed,
				credentials: account.removed ? [] : [{ id: "one", label: "Phone" }],
			}),
		),
		http.delete("*/user/passkeys/:credentialId", () => {
			account.removals += 1;
			if (answer === "refused") {
				account.protectionEnabled = true;
				return HttpResponse.json(
					{
						status: 409,
						title: "Conflict",
						detail: "Turn off personal admin protection before you remove your last passkey.",
					},
					{ status: 409 },
				);
			}
			account.removed = true;
			return new HttpResponse(null, { status: 200 });
		}),
	);
	return account;
}

async function passkeys() {
	const region = await screen.findByRole("region", { name: "Passkeys" }, ROUTE_RENDER_WAIT);
	await within(region).findByText("Phone");
	return within(region);
}

describe("passkeys on the settings page", () => {
	it("offers a person without an admin role their first passkey", async () => {
		server.use(
			http.get("*/user", () =>
				HttpResponse.json({ ...currentUser, appRole: "USER", roles: ["ROLE_USER"] }),
			),
			http.get("*/user/passkeys", () =>
				HttpResponse.json({
					assuranceEnforced: true,
					protectionEnabled: false,
					recoveryRequired: false,
					instanceAdminRequired: true,
					workspaceAdminRequired: false,
					verified: false,
					credentials: [],
				}),
			),
		);
		renderRouteAt("/settings/security");
		const region = await screen.findByRole("region", { name: "Passkeys" }, ROUTE_RENDER_WAIT);
		const add = await within(region).findByRole("button", { name: "Add passkey" });
		expect(add.getAttribute("aria-disabled")).not.toBe("true");
	});

	it("shows new recovery codes once, also to a reader who left Security while the server made them", async () => {
		servePasskeys(true);
		const made = deferred();
		server.use(
			http.post("*/user/passkeys/recovery-codes", async () => {
				await made.promise;
				return HttpResponse.json({ codes: ["synthetic-recovery-code"] });
			}),
		);
		renderRouteAt("/settings/security");
		const region = await passkeys();
		await userEvent.click(region.getByRole("button", { name: "Create new recovery codes" }));
		await userEvent.click(await screen.findByRole("button", { name: "Create codes" }));
		await region.findByRole("button", { name: "Creating recovery codes…" });

		await userEvent.click(screen.getByRole("link", { name: "General" }));
		await screen.findByRole("region", { name: "General" });
		await userEvent.click(screen.getByRole("link", { name: "Security" }));
		const again = await passkeys();
		// A second request would make the codes of the first one invalid.
		expect(
			again.getByRole("button", { name: "Creating recovery codes…" }).getAttribute("aria-disabled"),
		).toBe("true");

		await userEvent.click(screen.getByRole("link", { name: "General" }));
		await screen.findByRole("region", { name: "General" });
		made.resolve();
		await userEvent.click(screen.getByRole("link", { name: "Security" }));
		const returned = await passkeys();
		await returned.findByText("synthetic-recovery-code");

		await userEvent.click(screen.getByRole("link", { name: "General" }));
		await screen.findByRole("region", { name: "General" });
		await userEvent.click(screen.getByRole("link", { name: "Security" }));
		const later = await passkeys();
		expect(later.queryByText("synthetic-recovery-code")).toBeNull();
	});

	it("asks for a confirmation before a second passkey is added, and starts no enrollment", async () => {
		const account = servePasskeys(false);
		renderRouteAt("/settings/security");
		const region = await passkeys();

		const register = region.getByRole("button", { name: "Add passkey" });
		expect(register.getAttribute("aria-disabled")).toBe("true");
		await userEvent.click(register);
		expect(account.enrollmentStarts).toBe(0);
		region.getByRole("button", { name: "Verify passkey" });
	});

	it("reads the status again when adding a passkey finds the confirmation expired, and asks once", async () => {
		const account = servePasskeys(true);
		renderRouteAt("/settings/security");
		const region = await passkeys();
		expect(region.queryByRole("button", { name: "Verify passkey" })).toBeNull();

		await userEvent.click(region.getByRole("button", { name: "Add passkey" }));
		const ask = within(await screen.findByRole("dialog", { name: "Add a passkey" }));
		await userEvent.click(ask.getByRole("button", { name: "Add passkey" }));

		await region.findByText(
			"Your passkey confirmation has expired. Verify your passkey again, then retry.",
			{},
			ROUTE_RENDER_WAIT,
		);
		await region.findByRole("button", { name: "Verify passkey" });
		await waitFor(() =>
			expect(
				region.getByRole("button", { name: "Add passkey" }).getAttribute("aria-disabled"),
			).toBe("true"),
		);
		// Refused before the browser prompt: nothing is created, sent or asked for again.
		expect(account.enrollmentStarts).toBe(1);
		expect(account.registrations).toBe(0);
	});

	it("says in place that a confirmation expired, and locks the changes until the next one", async () => {
		const account = servePasskeys(true);
		renderRouteAt("/settings/security");
		const region = await passkeys();
		expect(region.queryByRole("button", { name: "Verify passkey" })).toBeNull();

		await userEvent.click(region.getByRole("button", { name: "Remove Phone" }));
		await userEvent.click(await screen.findByRole("button", { name: "Remove passkey" }));

		await region.findByText(
			"Your passkey confirmation has expired. Verify your passkey again, then retry.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(account.removals).toBe(1);
		expect(region.queryByText(/Open your passkey settings/u)).toBeNull();
		await region.findByRole("button", { name: "Verify passkey" });
		await waitFor(() =>
			expect(
				region.getByRole("button", { name: "Remove Phone" }).getAttribute("aria-disabled"),
			).toBe("true"),
		);
		region.getByText("Phone");
	});

	it("removes the last passkey once, then reads that none is left", async () => {
		const account = serveLastPasskey("removed");
		renderRouteAt("/settings/security");
		const region = await passkeys();

		await userEvent.click(region.getByRole("button", { name: "Remove Phone" }));
		await userEvent.click(await screen.findByRole("button", { name: "Remove last passkey" }));

		await region.findByText(
			"No passkeys yet. Add one to protect admin access.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(account.removals).toBe(1);
		expect(region.queryByText("Phone")).toBeNull();
	});

	it("keeps the last passkey listed when the server refuses its removal, and does not send it again", async () => {
		const account = serveLastPasskey("refused");
		renderRouteAt("/settings/security");
		const region = await passkeys();

		await userEvent.click(region.getByRole("button", { name: "Remove Phone" }));
		await userEvent.click(await screen.findByRole("button", { name: "Remove last passkey" }));

		await region.findByText(
			"Turn off personal admin protection before you remove your last passkey.",
			{ selector: "[role='alert']" },
			ROUTE_RENDER_WAIT,
		);
		region.getByText("Phone");
		expect(region.queryByText(/No passkeys yet/u)).toBeNull();
		expect(account.removals).toBe(1);
	});

	it("clears a refused recovery code, returns focus to its field, and sends the next code once", async () => {
		servePasskeys(false);
		const codes: unknown[] = [];
		server.use(
			http.post(
				"*/user/passkeys/recovery",
				async ({ request }) => {
					codes.push(await request.json());
					return HttpResponse.json(
						{ status: 400, title: "Bad Request", detail: "This recovery code does not work." },
						{ status: 400 },
					);
				},
				{ once: true },
			),
			http.post("*/user/passkeys/recovery", async ({ request }) => {
				codes.push(await request.json());
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const user = userEvent.setup();
		renderRouteAt("/settings/security");
		const region = await passkeys();
		const recover = async (code: string) => {
			await user.type(region.getByLabelText("Recovery code"), code);
			await user.click(region.getByRole("button", { name: "Start recovery" }));
			const dialog = within(await screen.findByRole("alertdialog"));
			await user.click(dialog.getByRole("button", { name: "Start recovery" }));
		};
		await user.click(region.getByRole("button", { name: "Recover passkeys" }));

		await recover("first-code");
		await region.findByText("This recovery code does not work.", {}, ROUTE_RENDER_WAIT);
		expect(region.getByLabelText<HTMLInputElement>("Recovery code").value).toBe("");
		await waitFor(() =>
			expect(document.activeElement).toBe(region.getByLabelText("Recovery code")),
		);

		await recover("second-code");
		await waitFor(() =>
			expect(codes).toStrictEqual([{ code: "first-code" }, { code: "second-code" }]),
		);
		await waitFor(() => expect(region.queryByText("This recovery code does not work.")).toBeNull());
	});
});
