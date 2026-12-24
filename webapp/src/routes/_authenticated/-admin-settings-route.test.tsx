import { notifyManager, type QueryClient } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import {
	adminGetInstanceSettingsQueryKey,
	getPublicActivityPolicyQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	PublicActivityPolicy,
	PublicAddress,
	PublicUsagePolicy,
	RestoreHoldRaised,
} from "@/api/types.gen";
import { setPublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { testReadRetry } from "@/test/read-retry";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/settings", "/admin/users"), ROUTE_RENDER_WAIT.timeout);

// The footer flag lives as long as the document; each test starts from a page that the server wrote with it off.
afterEach(() => {
	setPublicUsagePublished(false);
	vi.restoreAllMocks();
});

const settings = (revision: number) => ({
	silentModeEngaged: true,
	etag: `"${revision}"`,
	silentModeReason: "incident",
	silentModeChangedAt: "2026-08-03T08:00:00Z",
	silentModeChangedByAccountId: 42,
});

function activityPolicy(allowed: boolean, etag = '"1"'): PublicActivityPolicy {
	return { allowed, etag };
}

/** The public usage policy without a withdrawal. */
function usagePolicy(allowed: boolean): PublicUsagePolicy {
	return {
		allowed,
		withdrawals: [],
		withdrawalsUnreadable: false,
	};
}

type PolicyAnswer = { status: 200; body: PublicActivityPolicy } | { status: 403 | 503 };

/** Answers the instance policy GET with the answer the test last chose, counting each read. */
function servePolicy(initial: PolicyAnswer) {
	const read = { count: 0, answer: initial };
	server.use(
		http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
		http.get("*/admin/settings/public-activity", () => {
			read.count += 1;
			const { answer } = read;
			return answer.status === 200
				? HttpResponse.json(answer.body)
				: HttpResponse.json(
						{ status: answer.status, title: "Request failed" },
						{ status: answer.status },
					);
		}),
	);
	return read;
}

testReadRetry({
	path: "/admin/settings",
	endpoint: "*/admin/settings/public-activity",
	heading: "Public activity pages",
	loaded: { role: "switch", name: "Allow public activity pages" },
	refusalTitle: "You do not have access to the public activity setting",
	retrySubject: "public activity setting",
	prepare: () => {
		servePolicy({ status: 403 });
	},
	success: () => HttpResponse.json(activityPolicy(true)),
});

/** Reads the instance policy again through its generated key, as a returning admin does. */
async function rereadPolicy(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey: getPublicActivityPolicyQueryKey() });
	});
}

describe("instance settings route", () => {
	it("sends If-Match and reloads current state after a stale release", async () => {
		const user = userEvent.setup();
		let reads = 0;
		let writes = 0;
		let ifMatch: string | null = null;
		server.use(
			http.get("*/admin/settings", () => {
				reads += 1;
				return HttpResponse.json(settings(reads));
			}),
			http.patch("*/admin/settings/silent-mode", ({ request }) => {
				writes += 1;
				ifMatch = request.headers.get("If-Match");
				return HttpResponse.json(
					{ status: 412, title: "Instance settings changed" },
					{ status: 412 },
				);
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Turn off silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		await user.type(within(dialog).getByLabelText(/Enter turn off to confirm/u), "turn off");
		await user.click(within(dialog).getByRole("button", { name: "Turn off silent mode" }));

		await waitFor(() => expect(reads).toBe(2));
		expect(ifMatch).toBe('"1"');
		expect(writes).toBe(1);
		await screen.findByText(/Check the current state, then try again/u);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
	});

	it("saves the whole operator statement against the revision it loaded, and reloads it when stale", async () => {
		const user = userEvent.setup();
		let reads = 0;
		let ifMatch: string | null = null;
		let body: unknown;
		server.use(
			http.get("*/admin/settings/operator", () => {
				reads += 1;
				return HttpResponse.json({
					name: "Example University",
					notEmployer: true,
					etag: `"${reads}"`,
				});
			}),
			http.put("*/admin/settings/operator", async ({ request }) => {
				ifMatch = request.headers.get("If-Match");
				body = await request.json();
				return HttpResponse.json({ status: 412, title: "Changed" }, { status: 412 });
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole(
				"switch",
				{ name: "Not the employer of the people who use this server" },
				ROUTE_RENDER_WAIT,
			),
		);
		await user.click(screen.getByRole("button", { name: "Save" }));

		await waitFor(() => expect(reads).toBe(2));
		expect(ifMatch).toBe('"1"');
		expect(body).toStrictEqual({
			name: "Example University",
			statementUrl: null,
			notEmployer: false,
			supportResources: null,
		});
		await screen.findByText(/Someone changed the instance settings after you loaded this page/u);
		// The saved statement has not changed, so the admin's edit stays and the next save sends the new revision.
		expect(
			screen.getByRole("switch", { name: "Not the employer of the people who use this server" }),
		).toHaveProperty("ariaChecked", "false");
	});

	it("saves the statement after silent mode was turned off, with the revision that the change made", async () => {
		const user = userEvent.setup();
		// One settings row: its version is the revision that both reads carry.
		let version = 0;
		let engaged = true;
		const putIfMatch: (string | null)[] = [];
		server.use(
			http.get("*/admin/settings", () =>
				HttpResponse.json({ silentModeEngaged: engaged, etag: `"${version}"` }),
			),
			http.patch("*/admin/settings/silent-mode", () => {
				engaged = false;
				version += 1;
				return HttpResponse.json({ silentModeEngaged: engaged, etag: `"${version}"` });
			}),
			http.get("*/admin/settings/operator", () =>
				HttpResponse.json({ notEmployer: false, etag: `"${version}"` }),
			),
			http.put("*/admin/settings/operator", ({ request }) => {
				putIfMatch.push(request.headers.get("If-Match"));
				version += 1;
				return HttpResponse.json({
					name: "Example University",
					notEmployer: false,
					etag: `"${version}"`,
				});
			}),
		);
		renderRouteAt("/admin/settings");

		await user.type(
			await screen.findByRole("textbox", { name: "Name" }, ROUTE_RENDER_WAIT),
			"Example University",
		);
		await user.click(
			await screen.findByRole("button", { name: "Turn off silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		await user.type(within(dialog).getByLabelText(/Enter turn off to confirm/u), "turn off");
		await user.click(within(dialog).getByRole("button", { name: "Turn off silent mode" }));
		await screen.findByText(/Silent mode is off/u);

		// The revision changed under the form: what the admin typed stays, and the save carries the new one.
		expect(screen.getByRole("textbox", { name: "Name" })).toHaveProperty(
			"value",
			"Example University",
		);
		await user.click(screen.getByRole("button", { name: "Save" }));

		await screen.findByText(/Statement saved/u);
		expect(putIfMatch).toStrictEqual(['"1"']);
	});

	it("keeps release disabled when stale settings cannot be reloaded", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1)), { once: true }),
			// The reload the 412 triggers is the one that has to fail.
			http.get("*/admin/settings", () =>
				HttpResponse.json({ title: "Unavailable" }, { status: 503 }),
			),
			http.patch("*/admin/settings/silent-mode", () =>
				HttpResponse.json({ status: 412, title: "Instance settings changed" }, { status: 412 }),
			),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Turn off silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		await user.type(within(dialog).getByLabelText(/Enter turn off to confirm/u), "turn off");
		await user.click(within(dialog).getByRole("button", { name: "Turn off silent mode" }));

		await screen.findByText("We could not verify the current instance settings");
		await within(dialog).findByText(/The current settings could not be verified/u);
		expect(
			within(dialog).getByRole<HTMLButtonElement>("button", { name: "Turn off silent mode" })
				.disabled,
		).toBe(true);
	});

	it("turns silent mode on when the settings cannot be read, and keeps the typed reason after a failure", async () => {
		const user = userEvent.setup();
		const bodies: unknown[] = [];
		server.use(
			http.get("*/admin/settings", () =>
				HttpResponse.json({ title: "Unavailable" }, { status: 503 }),
			),
			http.patch(
				"*/admin/settings/silent-mode",
				async ({ request }) => {
					bodies.push(await request.json());
					return HttpResponse.json({ title: "Unavailable" }, { status: 503 });
				},
				{ once: true },
			),
			http.patch("*/admin/settings/silent-mode", async ({ request }) => {
				bodies.push(await request.json());
				return HttpResponse.json(settings(2));
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Turn on silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("dialog");
		await user.type(within(dialog).getByRole("textbox"), "bad feedback");
		const confirm = within(dialog).getByRole("button", { name: "Turn on silent mode" });
		await user.click(confirm);
		await screen.findByText("Unavailable");
		expect(within(dialog).getByRole("textbox")).toHaveProperty("value", "bad feedback");

		await waitFor(() => expect(confirm).toHaveProperty("disabled", false));
		await user.click(confirm);

		await screen.findByText(/Silent mode is on\. Workspace/u);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(bodies).toStrictEqual([
			{ engaged: true, reason: "bad feedback" },
			{ engaged: true, reason: "bad feedback" },
		]);
	});

	it("turns silent mode on while the first read of the settings never answers", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/admin/settings", async () => {
				await deferred().promise;
			}),
			http.patch("*/admin/settings/silent-mode", () => HttpResponse.json(settings(2))),
		);
		renderRouteAt("/admin/settings");

		await screen.findByText("Checking…", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Turn off silent mode…" })).toBeNull();
		await user.click(screen.getByRole("button", { name: "Turn on silent mode…" }));
		const dialog = await screen.findByRole("dialog");
		await user.click(within(dialog).getByRole("button", { name: "Turn on silent mode" }));

		await screen.findByRole("button", { name: "Turn off silent mode…" });
	});

	it("keeps a newer read when the answer of an earlier change comes late", async () => {
		const user = userEvent.setup();
		const answer = deferred();
		let read = { silentModeEngaged: false, etag: '"1"' };
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(read)),
			http.patch("*/admin/settings/silent-mode", async () => {
				await answer.promise;
				return HttpResponse.json(settings(2));
			}),
		);
		const queryClient = renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Turn on silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("dialog");
		await user.click(within(dialog).getByRole("button", { name: "Turn on silent mode" }));

		// Another admin turned it off again, and this page read that before the answer came.
		read = { silentModeEngaged: false, etag: '"3"' };
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: adminGetInstanceSettingsQueryKey() });
		});
		server.use(
			http.get("*/admin/settings", async () => {
				await deferred().promise;
			}),
		);
		answer.resolve();

		await screen.findByText(/Silent mode changed again after you saved it/u);
		expect(screen.queryByText("Silent mode is on: workspace delivery is blocked")).toBeNull();
		expect(screen.queryByRole("button", { name: "Turn off silent mode…" })).toBeNull();
		await screen.findByRole("button", { name: "Turn on silent mode…" });
	});

	it("closes the dialog and shows On when the reads after turning it on never answer", async () => {
		const user = userEvent.setup();
		server.use(
			http.get(
				"*/admin/settings",
				() => HttpResponse.json({ silentModeEngaged: false, etag: '"1"' }),
				{ once: true },
			),
			http.get("*/admin/settings", async () => {
				await deferred().promise;
			}),
			http.patch("*/admin/settings/silent-mode", () => HttpResponse.json(settings(2))),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Turn on silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("dialog");
		await user.click(within(dialog).getByRole("button", { name: "Turn on silent mode" }));

		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		const release = await screen.findByRole("button", { name: "Turn off silent mode…" });
		await waitFor(() => expect(release).toHaveProperty("disabled", false));
	});

	it("keeps the open dialog while a failed read of the settings starts again", async () => {
		const user = userEvent.setup();
		const again = deferred();
		server.use(
			http.get("*/admin/settings", () =>
				HttpResponse.json({ title: "Unavailable" }, { status: 503 }),
			),
		);
		const queryClient = renderRouteAt("/admin/settings");

		await screen.findByText("We could not load instance settings", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Turn on silent mode…" }));
		await user.type(within(await screen.findByRole("dialog")).getByRole("textbox"), "bad feedback");
		server.use(
			http.get("*/admin/settings", async () => {
				await again.promise;
				return HttpResponse.json({ title: "Unavailable" }, { status: 503 });
			}),
		);
		await act(async () => {
			void queryClient.refetchQueries({ queryKey: adminGetInstanceSettingsQueryKey() });
			const told = deferred();
			notifyManager.schedule(() => told.resolve());
			await told.promise;
		});

		await waitFor(() =>
			expect(queryClient.isFetching({ queryKey: adminGetInstanceSettingsQueryKey() })).toBe(1),
		);
		expect(within(screen.getByRole("dialog")).getByRole("textbox")).toHaveProperty(
			"value",
			"bad feedback",
		);
		again.resolve();
	});

	it("keeps the typed reason when the instance settings change meanwhile", async () => {
		const user = userEvent.setup();
		let revision = 1;
		server.use(
			http.get("*/admin/settings", () =>
				HttpResponse.json({ silentModeEngaged: false, etag: `"${revision}"` }),
			),
		);
		const queryClient = renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Turn on silent mode…" }, ROUTE_RENDER_WAIT),
		);
		await user.type(within(await screen.findByRole("dialog")).getByRole("textbox"), "bad feedback");
		revision = 2;
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: adminGetInstanceSettingsQueryKey() });
			// TanStack Query tells React about a settled read later, in the order of this queue.
			const told = deferred();
			notifyManager.schedule(() => told.resolve());
			await told.promise;
		});

		expect(within(screen.getByRole("dialog")).getByRole("textbox")).toHaveProperty(
			"value",
			"bad feedback",
		);
	});

	it("asks for a fresh sign-in when turning silent mode off is refused", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.patch("*/admin/settings/silent-mode", () =>
				HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				),
			),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Turn off silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		await user.type(within(dialog).getByLabelText(/Enter turn off to confirm/u), "turn off");
		await user.click(within(dialog).getByRole("button", { name: "Turn off silent mode" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
	});

	it.each([
		{ recipient: "  ops@example.org ", expectedBody: { to: "ops@example.org" } },
		{ recipient: " ", expectedBody: {} },
	])(
		"posts $expectedBody to the test-email endpoint and shows that the mail server accepted the email",
		async ({ recipient, expectedBody }) => {
			const user = userEvent.setup();
			const success = vi.spyOn(toast, "success");
			const warning = vi.spyOn(toast, "warning");
			let body: unknown;
			server.use(
				http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
				http.post("*/admin/email/test", async ({ request }) => {
					body = await request.json();
					return HttpResponse.json({
						outcome: "SENT",
						to: "ops@example.org",
						messageId: "<abc@hephaestus.example>",
					});
				}),
			);
			renderRouteAt("/admin/settings");

			const input = await screen.findByRole("textbox", { name: "Recipient" }, ROUTE_RENDER_WAIT);
			await user.type(input, recipient);
			await user.click(screen.getByRole("button", { name: "Send test email" }));

			await screen.findByText("Handed to mail server");
			expect(body).toStrictEqual(expectedBody);
			await screen.findByText("<abc@hephaestus.example>");
			// The card reports the outcome, and no toast repeats it.
			expect(success).not.toHaveBeenCalled();
			expect(warning).not.toHaveBeenCalled();
		},
	);

	it("shows that the last email was not sent, and reads it again after a test email", async () => {
		const user = userEvent.setup();
		const at = "2026-12-21T10:00:00Z";
		let status: Record<string, unknown> = {
			configured: true,
			lastEmail: { result: "NOT_SENT", at },
			waitingForRetry: 2,
		};
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.get("*/admin/email/status", () => HttpResponse.json(status)),
			http.post("*/admin/email/test", () => {
				status = { configured: true, lastEmail: { result: "SENT", at }, waitingForRetry: 0 };
				return HttpResponse.json({ outcome: "SENT", to: "ops@example.org" });
			}),
		);
		renderRouteAt("/admin/settings");

		await screen.findByText("Not sent", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("2 emails wait for another try.");
		await user.click(screen.getByRole("button", { name: "Send test email" }));

		await screen.findByText("Sent");
		expect(screen.queryByText("Not sent")).toBeNull();
		expect(screen.queryByText("2 emails wait for another try.")).toBeNull();
	});

	it("names the stop a withheld test email hit", async () => {
		const user = userEvent.setup();
		const warning = vi.spyOn(toast, "warning");
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.post("*/admin/email/test", () => HttpResponse.json({ outcome: "SILENT_MODE" })),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("button", { name: "Send test email" }, ROUTE_RENDER_WAIT),
		);

		// The card reports the outcome, and no toast repeats it.
		await screen.findByText("Withheld by silent mode");
		expect(warning).not.toHaveBeenCalled();
		expect(screen.queryByText("Handed to mail server")).toBeNull();
	});

	it("does not leave a previous success visible after the next request fails", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.post(
				"*/admin/email/test",
				() => HttpResponse.json({ outcome: "SENT", to: "ops@example.org" }),
				{ once: true },
			),
			http.post("*/admin/email/test", () =>
				HttpResponse.json({ title: "Unavailable" }, { status: 503 }),
			),
		);
		renderRouteAt("/admin/settings");

		const send = await screen.findByRole("button", { name: "Send test email" }, ROUTE_RENDER_WAIT);
		await user.click(send);
		await screen.findByText("Handed to mail server");
		await user.click(send);

		await screen.findByText("Unavailable");
		expect(screen.queryByText("Handed to mail server")).toBeNull();
	});

	it("can test email when the instance settings cannot be loaded", async () => {
		const user = userEvent.setup();
		server.use(
			http.get("*/admin/settings", () =>
				HttpResponse.json({ title: "Unavailable" }, { status: 503 }),
			),
			http.post("*/admin/email/test", () =>
				HttpResponse.json({ outcome: "SENT", to: "ops@example.org" }),
			),
		);
		renderRouteAt("/admin/settings");

		await screen.findByText("We could not load instance settings", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Send test email" }));

		await screen.findByText("Handed to mail server");
		expect(screen.queryByRole("button", { name: "Turn off silent mode…" })).toBeNull();
	});

	it("allows public activity pages for the instance, and asks for a fresh sign-in when refused", async () => {
		const user = userEvent.setup();
		const puts: unknown[] = [];
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.get("*/admin/settings/public-activity", () => HttpResponse.json(activityPolicy(false))),
			http.put("*/admin/settings/public-activity", async ({ request }) => {
				puts.push(await request.json());
				return HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				);
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("switch", { name: "Allow public activity pages" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(puts).toStrictEqual([{ allowed: true }]));
		await screen.findByRole("dialog", { name: "Confirm access" });
	});

	it("saves the statement after public activity pages were allowed, with the revision that the change made", async () => {
		const user = userEvent.setup();
		// One settings row: its version is the revision that the statement carries.
		let version = 0;
		let allowed = false;
		const putIfMatch: (string | null)[] = [];
		server.use(
			http.get("*/admin/settings/public-activity", () =>
				HttpResponse.json(activityPolicy(allowed)),
			),
			http.put("*/admin/settings/public-activity", () => {
				allowed = true;
				version += 1;
				return HttpResponse.json(activityPolicy(allowed));
			}),
			http.get("*/admin/settings/operator", () =>
				HttpResponse.json({ notEmployer: false, etag: `"${version}"` }),
			),
			http.put("*/admin/settings/operator", ({ request }) => {
				putIfMatch.push(request.headers.get("If-Match"));
				return HttpResponse.json({
					name: "Example University",
					notEmployer: false,
					etag: `"${version + 1}"`,
				});
			}),
		);
		renderRouteAt("/admin/settings");

		await user.type(
			await screen.findByRole("textbox", { name: "Name" }, ROUTE_RENDER_WAIT),
			"Example University",
		);
		await user.click(screen.getByRole("switch", { name: "Allow public activity pages" }));
		await waitFor(() =>
			expect(screen.getByRole("switch", { name: "Allow public activity pages" })).toHaveProperty(
				"ariaChecked",
				"true",
			),
		);
		await user.click(screen.getByRole("button", { name: "Save" }));

		await screen.findByText(/Statement saved/u);
		expect(putIfMatch).toStrictEqual(['"1"']);
	});

	it("changes public activity pages with the current revision, and reads again after a refusal", async () => {
		const user = userEvent.setup();
		let etag = '"4"';
		const puts: unknown[] = [];
		server.use(
			http.get("*/admin/settings/public-activity", () =>
				HttpResponse.json(activityPolicy(true, etag)),
			),
			http.put("*/admin/settings/public-activity", async ({ request }) => {
				puts.push([request.headers.get("If-Match"), await request.json()]);
				etag = '"5"';
				return HttpResponse.json(
					{ status: 412, title: "Precondition failed", detail: "Reload this page." },
					{ status: 412 },
				);
			}),
		);
		renderRouteAt("/admin/settings");

		const name = "Allow public activity pages";
		await user.click(await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT));
		await screen.findByText(/^The instance settings changed\. Check the current state/u);
		await waitFor(async () => {
			await user.click(screen.getByRole("switch", { name }));
			expect(puts).toContainEqual(['"5"', { allowed: false }]);
		});

		expect(puts[0]).toStrictEqual(['"4"', { allowed: false }]);
	});

	it("shows the instance's choice after it is allowed", async () => {
		const user = userEvent.setup();
		let allowed = false;
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.get("*/admin/settings/public-activity", () =>
				HttpResponse.json(activityPolicy(allowed)),
			),
			http.put("*/admin/settings/public-activity", () => {
				allowed = true;
				return HttpResponse.json(activityPolicy(allowed));
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole("switch", { name: "Allow public activity pages" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(
				screen
					.getByRole("switch", { name: "Allow public activity pages" })
					.getAttribute("aria-checked"),
			).toBe("true"),
		);
	});

	it("withdraws a refused public activity setting, also when an earlier change is accepted, and shows only a fresh read", async () => {
		const policy = servePolicy({ status: 200, body: activityPolicy(false) });
		const accepted = deferred();
		const puts: unknown[] = [];
		server.use(
			http.put("*/admin/settings/public-activity", async ({ request }) => {
				puts.push(await request.json());
				await accepted.promise;
				return HttpResponse.json(activityPolicy(true));
			}),
		);
		const user = userEvent.setup();
		const queryClient = renderRouteAt("/admin/settings");
		try {
			await user.click(
				await screen.findByRole(
					"switch",
					{ name: "Allow public activity pages" },
					ROUTE_RENDER_WAIT,
				),
			);
			await waitFor(() => expect(puts).toStrictEqual([{ allowed: true }]));

			policy.answer = { status: 403 };
			await rereadPolicy(queryClient);
			expect(policy.count).toBe(2);
			await screen.findByText("You do not have access to the public activity setting");
			expect(screen.queryByRole("switch", { name: "Allow public activity pages" })).toBeNull();
			expect(screen.queryByText("Off. No workspace can publish a page.")).toBeNull();
			expect(screen.queryByRole("button", { name: "Retry (public activity setting)" })).toBeNull();

			accepted.resolve();
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(screen.queryByRole("switch", { name: "Allow public activity pages" })).toBeNull();
			screen.getByText("You do not have access to the public activity setting");

			policy.answer = { status: 503 };
			await rereadPolicy(queryClient);
			await screen.findByText("We could not load the public activity setting");
			expect(screen.queryByRole("switch", { name: "Allow public activity pages" })).toBeNull();
			expect(screen.queryByText("This setting may be out of date")).toBeNull();

			const readsBeforeRetry = policy.count;
			policy.answer = { status: 200, body: activityPolicy(true) };
			await user.click(screen.getByRole("button", { name: "Retry (public activity setting)" }));
			const fresh = await screen.findByRole("switch", { name: "Allow public activity pages" });
			expect(fresh.getAttribute("aria-checked")).toBe("true");
			screen.getByText("On. Workspaces can publish their page.");
			expect(policy.count).toBe(readsBeforeRetry + 1);
			expect(puts).toHaveLength(1);
		} finally {
			accepted.resolve();
		}
	});

	it("asks before it publishes Hephaestus in numbers, and keeps the saved choice beside a failed refresh", async () => {
		const user = userEvent.setup();
		const puts: unknown[] = [];
		let reads = 0;
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			// The first read finds the page off; every read after the change fails.
			http.get(
				"*/admin/settings/public-usage",
				() => {
					reads += 1;
					return HttpResponse.json(usagePolicy(false));
				},
				{ once: true },
			),
			http.get("*/admin/settings/public-usage", () => {
				reads += 1;
				return HttpResponse.json({ status: 503, title: "Service Unavailable" }, { status: 503 });
			}),
			http.put("*/admin/settings/public-usage", async ({ request }) => {
				puts.push(await request.json());
				return HttpResponse.json(usagePolicy(true));
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole(
				"switch",
				{ name: "Publish Hephaestus in numbers" },
				ROUTE_RENDER_WAIT,
			),
		);
		expect(puts).toStrictEqual([]);
		await user.click(await screen.findByRole("button", { name: "Publish figures" }));

		await waitFor(() => expect(puts).toStrictEqual([{ allowed: true }]));
		await screen.findByText("This setting may be out of date");
		expect(reads).toBeGreaterThan(1);
		const published = screen.getByRole("switch", { name: "Publish Hephaestus in numbers" });
		expect(published.getAttribute("aria-checked")).toBe("true");
	});

	it("links Hephaestus in numbers in the footer after a confirmed change, also after every query reads again, without reading the figures", async () => {
		const user = userEvent.setup();
		const figureReads: string[] = [];
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.get("*/admin/settings/public-usage", () => HttpResponse.json(usagePolicy(false)), {
				once: true,
			}),
			http.get("*/admin/settings/public-usage", () => HttpResponse.json(usagePolicy(true))),
			http.put("*/admin/settings/public-usage", () => HttpResponse.json(usagePolicy(true))),
			http.get("*/public/usage", ({ request }) => {
				figureReads.push(request.url);
				return HttpResponse.json({ periods: [] });
			}),
		);
		const queryClient = renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole(
				"switch",
				{ name: "Publish Hephaestus in numbers" },
				ROUTE_RENDER_WAIT,
			),
		);
		expect(screen.queryByRole("link", { name: "Hephaestus in numbers" })).toBeNull();
		await user.click(await screen.findByRole("button", { name: "Publish figures" }));
		await screen.findByRole("link", { name: "Hephaestus in numbers" });

		// Passkey changes and session recovery read every query again; the confirmed answer stays.
		await act(async () => queryClient.invalidateQueries());
		expect(screen.getByRole("link", { name: "Hephaestus in numbers" }).getAttribute("href")).toBe(
			"/usage",
		);
		expect(figureReads).toStrictEqual([]);
	});

	it("lets an admin turn Hephaestus in numbers off again while the read after a change is still open", async () => {
		const user = userEvent.setup();
		const puts: unknown[] = [];
		const refresh = deferred();
		const refreshStarted = deferred();
		server.use(
			http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
			http.get("*/admin/settings/public-usage", () => HttpResponse.json(usagePolicy(false)), {
				once: true,
			}),
			// The read after the change answers only when the test lets it.
			http.get("*/admin/settings/public-usage", async () => {
				refreshStarted.resolve();
				await refresh.promise;
				return HttpResponse.json(usagePolicy(false));
			}),
			http.put(
				"*/admin/settings/public-usage",
				async ({ request }) => {
					puts.push(await request.json());
					return HttpResponse.json(usagePolicy(true));
				},
				{ once: true },
			),
			http.put("*/admin/settings/public-usage", async ({ request }) => {
				puts.push(await request.json());
				return HttpResponse.json(usagePolicy(false));
			}),
		);
		renderRouteAt("/admin/settings");

		await user.click(
			await screen.findByRole(
				"switch",
				{ name: "Publish Hephaestus in numbers" },
				ROUTE_RENDER_WAIT,
			),
		);
		await user.click(await screen.findByRole("button", { name: "Publish figures" }));
		const published = screen.getByRole("switch", { name: "Publish Hephaestus in numbers" });
		await waitFor(() => expect(published.getAttribute("aria-checked")).toBe("true"));

		try {
			// The read after the change is open while the admin turns publication off again.
			await refreshStarted.promise;
			await user.click(published);
			await waitFor(() => expect(puts).toStrictEqual([{ allowed: true }, { allowed: false }]));
			await waitFor(() => expect(published.getAttribute("aria-checked")).toBe("false"));
		} finally {
			refresh.resolve();
		}
	});

	it("keeps the last public activity setting beside a failed refresh, and shows the next read", async () => {
		const policy = servePolicy({ status: 200, body: activityPolicy(true) });
		const puts: unknown[] = [];
		server.use(
			http.put("*/admin/settings/public-activity", async ({ request }) => {
				puts.push(await request.json());
				return HttpResponse.json(activityPolicy(false));
			}),
		);
		const user = userEvent.setup();
		const queryClient = renderRouteAt("/admin/settings");
		const loaded = await screen.findByRole(
			"switch",
			{ name: "Allow public activity pages" },
			ROUTE_RENDER_WAIT,
		);
		expect(loaded.getAttribute("aria-checked")).toBe("true");

		policy.answer = { status: 503 };
		await rereadPolicy(queryClient);
		expect(policy.count).toBe(2);
		await screen.findByText("This setting may be out of date");
		expect(
			screen
				.getByRole("switch", { name: "Allow public activity pages" })
				.getAttribute("aria-checked"),
		).toBe("true");
		screen.getByText("On. Workspaces can publish their page.");

		policy.answer = { status: 200, body: activityPolicy(false) };
		await user.click(screen.getByRole("button", { name: "Retry (public activity setting)" }));
		await screen.findByText("Off. No workspace can publish a page.");
		expect(screen.queryByText("This setting may be out of date")).toBeNull();
		expect(policy.count).toBe(3);
		expect(puts).toStrictEqual([]);
	});

	it.each([
		{
			status: 403 as const,
			title: "You do not have access to the public activity setting",
			retry: false,
		},
		{ status: 503 as const, title: "We could not load the public activity setting", retry: true },
	])(
		"offers no public activity switch when the first read answers $status",
		async ({ status, title, retry }) => {
			servePolicy({ status });
			renderRouteAt("/admin/settings");

			await screen.findByText(title, undefined, ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("switch", { name: "Allow public activity pages" })).toBeNull();
			expect(
				screen.queryByRole("button", { name: "Retry (public activity setting)" }) !== null,
			).toBe(retry);
		},
	);
});

const off = (revision: number, accountId: number) => ({
	silentModeEngaged: false,
	etag: `"${revision}"`,
	silentModeChangedAt: "2026-08-04T09:00:00Z",
	silentModeChangedByAccountId: accountId,
});

type SettingsAnswer =
	| { status: 200; body: ReturnType<typeof settings> | ReturnType<typeof off> }
	| { status: 403 | 503 };

/** Answers the instance settings GET with the answer the test last chose, counting each read. */
function serveSettings(initial: SettingsAnswer) {
	const read = { count: 0, answer: initial };
	server.use(
		http.get("*/admin/settings", () => {
			read.count += 1;
			const { answer } = read;
			return answer.status === 200
				? HttpResponse.json(answer.body)
				: HttpResponse.json(
						{ status: answer.status, title: "Request failed" },
						{ status: answer.status },
					);
		}),
		http.get("*/admin/settings/public-activity", () => HttpResponse.json(activityPolicy(false))),
	);
	return read;
}

/** Reads the instance settings again through their generated key, as a returning admin does. */
async function rereadSettings(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey: adminGetInstanceSettingsQueryKey() });
	});
}

/** Nothing the refused `settings(…)` read said, and no control that acts on it, stays on screen. */
function expectSettingsWithdrawn() {
	expectSettingsNotShown();
	expect(screen.queryByRole("button", { name: /silent mode…/u })).toBeNull();
}

/** Nothing the refused `settings(…)` read said stays on screen, and no open dialog. */
function expectSettingsNotShown() {
	expect(screen.queryByText("Silent mode is on: workspace delivery is blocked")).toBeNull();
	expect(screen.queryAllByText(/incident/u)).toStrictEqual([]);
	expect(screen.queryAllByText(/account #42/u)).toStrictEqual([]);
	expect(screen.queryByRole("alertdialog")).toBeNull();
	expect(screen.queryByRole("dialog")).toBeNull();
}

describe("silent mode settings read", () => {
	it("withdraws refused settings from the page and the banner, also through a later outage, and shows only a fresh read", async () => {
		const read = serveSettings({ status: 200, body: settings(1) });
		const user = userEvent.setup();
		const queryClient = renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Turn off silent mode…" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("alertdialog");
		screen.getByText("Silent mode is on: workspace delivery is blocked");

		read.answer = { status: 403 };
		await rereadSettings(queryClient);
		expect(read.count).toBe(2);
		await screen.findByText("You do not have access to instance settings");
		expectSettingsWithdrawn();
		expect(screen.queryByRole("button", { name: "Retry (instance settings)" })).toBeNull();
		screen.getByRole("button", { name: "Send test email" });
		await screen.findByRole("switch", { name: "Allow public activity pages" });

		read.answer = { status: 503 };
		await rereadSettings(queryClient);
		expect(read.count).toBe(3);
		await screen.findByText("We could not load instance settings");
		// An outage tells nothing about access, so the brake is there again, without what was refused.
		expectSettingsNotShown();
		screen.getByRole("button", { name: "Turn on silent mode…" });
		expect(screen.queryByText("We could not verify the current instance settings")).toBeNull();

		read.answer = { status: 200, body: off(2, 7) };
		await user.click(screen.getByRole("button", { name: "Retry (instance settings)" }));
		await screen.findByText(/last changed by account #7/u);
		screen.getByRole("button", { name: "Turn on silent mode…" });
		expect(screen.queryByText("Silent mode is on: workspace delivery is blocked")).toBeNull();
		expect(read.count).toBe(4);
	});

	it("withdraws a refused banner on another admin page, also through a later outage", async () => {
		const read = serveSettings({ status: 200, body: settings(1) });
		const user = userEvent.setup();
		const queryClient = renderRouteAt("/admin/users");
		await screen.findByText(
			"Silent mode is on: workspace delivery is blocked",
			undefined,
			ROUTE_RENDER_WAIT,
		);

		read.answer = { status: 403 };
		await rereadSettings(queryClient);
		await screen.findByText("You do not have access to the instance delivery state");
		expectSettingsWithdrawn();
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

		read.answer = { status: 503 };
		await rereadSettings(queryClient);
		await screen.findByText("We could not load the instance delivery state");
		expectSettingsWithdrawn();

		read.answer = { status: 200, body: settings(2) };
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByText("Silent mode is on: workspace delivery is blocked");
		expect(read.count).toBe(4);
	});

	it("keeps refused settings refused when an earlier change is accepted, and shows only a fresh read", async () => {
		const read = serveSettings({ status: 200, body: off(1, 7) });
		const accepted = deferred();
		const patches: unknown[] = [];
		server.use(
			http.patch("*/admin/settings/silent-mode", async ({ request }) => {
				patches.push(await request.json());
				await accepted.promise;
				return HttpResponse.json(settings(2));
			}),
		);
		const user = userEvent.setup();
		const queryClient = renderRouteAt("/admin/settings");
		try {
			await user.click(
				await screen.findByRole("button", { name: "Turn on silent mode…" }, ROUTE_RENDER_WAIT),
			);
			const dialog = await screen.findByRole("dialog", { name: "Turn on silent mode" });
			await user.type(
				within(dialog).getByLabelText("Why are you silencing the instance?"),
				"incident",
			);
			await user.click(within(dialog).getByRole("button", { name: "Turn on silent mode" }));
			await waitFor(() => expect(patches).toStrictEqual([{ engaged: true, reason: "incident" }]));

			read.answer = { status: 403 };
			await rereadSettings(queryClient);
			await screen.findByText("You do not have access to instance settings");
			expectSettingsWithdrawn();

			accepted.resolve();
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expectSettingsWithdrawn();
			screen.getByText("You do not have access to instance settings");

			read.answer = { status: 200, body: settings(3) };
			await rereadSettings(queryClient);
			await screen.findByText("Silent mode is on: workspace delivery is blocked");
			await screen.findByRole("button", { name: "Turn off silent mode…" });
			expect(patches).toHaveLength(1);
		} finally {
			accepted.resolve();
		}
	});

	it("keeps the last settings, a drafted reason and Turn on beside a failed refresh", async () => {
		const read = serveSettings({ status: 200, body: off(1, 7) });
		const patches: unknown[] = [];
		server.use(
			http.patch("*/admin/settings/silent-mode", async ({ request }) => {
				patches.push(await request.json());
				read.answer = { status: 200, body: settings(2) };
				return HttpResponse.json(settings(2));
			}),
		);
		const user = userEvent.setup();
		const queryClient = renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Turn on silent mode…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("dialog", { name: "Turn on silent mode" });
		const reason = within(dialog).getByLabelText<HTMLTextAreaElement>(
			"Why are you silencing the instance?",
		);
		await user.type(reason, "outage");

		read.answer = { status: 503 };
		await rereadSettings(queryClient);
		expect(read.count).toBe(2);
		await screen.findByText("We could not verify the current instance settings");
		// The open modal dialog sets aria-hidden on the page behind it, which includes its Retry.
		screen.getByRole("button", { name: "Retry (instance settings)", hidden: true });
		screen.getByText(/last changed by account #7/u);
		expect(reason.value).toBe("outage");

		await user.click(within(dialog).getByRole("button", { name: "Turn on silent mode" }));
		await screen.findByText("Silent mode is on: workspace delivery is blocked");
		expect(patches).toStrictEqual([{ engaged: true, reason: "outage" }]);
	});
});

/** The server keeps microseconds: a stop names the barrier by this string, exactly as read. */
const HELD_SINCE = "2026-12-21T08:00:00.123456Z";

const LIFTED_AT = "2026-12-21T08:18:00.654321Z";

function heldSend(id: string, kind: string) {
	return {
		id,
		kind,
		outcome: "PENDING",
		createdAt: "2026-12-21T07:59:00Z",
		workspaceSlug: "course-team",
	};
}

function heldBarrier(content: ReturnType<typeof heldSend>[], nextCursor?: string) {
	return {
		state: "UP",
		heldSince: HELD_SINCE,
		counts: [{ outcome: "PENDING", sends: 2 }],
		someNotListed: false,
		sends: { content, ...(nextCursor !== undefined && { nextCursor }) },
	};
}

/** Answers the instance reads around the card, and each barrier read from `pages` by its cursor. */
function serveBarrier(
	pages: Record<string, ReturnType<typeof heldBarrier> & { liftedAt?: string }>,
) {
	const reads: URL[] = [];
	server.use(
		http.get("*/admin/settings", () => HttpResponse.json(settings(1))),
		http.get("*/admin/settings/public-activity", () => HttpResponse.json(activityPolicy(false))),
		http.get("*/admin/restore-barrier", ({ request }) => {
			const url = new URL(request.url);
			reads.push(url);
			return HttpResponse.json(pages[url.searchParams.get("cursor") ?? ""]);
		}),
	);
	return reads;
}

function serveBarrierChange(path: "hold" | "stop-checks", answer: () => Response) {
	const bodies: unknown[] = [];
	server.use(
		http.post(`*/admin/restore-barrier/${path}`, async ({ request }) => {
			bodies.push(await request.json());
			return answer();
		}),
	);
	return bodies;
}

async function holdSendsAgain(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Hold sends again…" }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", { name: "Hold sends again?" });
	await user.click(within(dialog).getByRole("button", { name: "Hold sends again" }));
}

async function stopTheChecks(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Stop the checks…" }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", { name: "Stop the checks?" });
	await user.click(within(dialog).getByRole("button", { name: "Stop the checks" }));
}

describe("sends held after a restore", () => {
	// JSDOM has no viewport observer; the end of the list loads the next page only on a press here.
	beforeEach(() => {
		vi.stubGlobal("IntersectionObserver", ObserverStub);
	});

	const first = heldSend("00000000-0000-4000-8000-000000000001", "DELIVER_FEEDBACK");
	const second = heldSend("00000000-0000-4000-8000-000000000002", "SLACK_POST");

	const lifted = { ...heldBarrier([]), state: "LIFTED", liftedAt: LIFTED_AT, counts: [] };

	it("holds sends again with both timestamps exactly as read and refreshes the list", async () => {
		const user = userEvent.setup();
		const pages: Record<string, ReturnType<typeof heldBarrier>> = { "": lifted };
		const reads = serveBarrier(pages);
		const bodies = serveBarrierChange("hold", () => {
			const heldSince = "2026-12-21T09:00:00.333333Z";
			pages[""] = { ...heldBarrier([first, second]), heldSince };
			return HttpResponse.json({ heldSince, marked: 2 } satisfies RestoreHoldRaised);
		});
		renderRouteAt("/admin/settings");

		await holdSendsAgain(user);

		await screen.findByText("Hephaestus held 2 sends.");
		await screen.findByRole("button", { name: "Stop the checks…" });
		expect(bodies).toStrictEqual([{ heldSince: HELD_SINCE, liftedAt: LIFTED_AT }]);
		await waitFor(() => expect(reads).toHaveLength(2));
	});

	it("refreshes the list after a conflicting hold", async () => {
		const user = userEvent.setup();
		const reads = serveBarrier({ "": lifted });
		serveBarrierChange("hold", () =>
			HttpResponse.json({ status: 409, title: "Conflict" }, { status: 409 }),
		);
		renderRouteAt("/admin/settings");

		await holdSendsAgain(user);

		await screen.findByText(/No new hold started/u);
		await waitFor(() => expect(reads).toHaveLength(2));
	});

	it("keeps the hold action available when the audit write fails", async () => {
		const user = userEvent.setup();
		serveBarrier({ "": lifted });
		serveBarrierChange("hold", () =>
			HttpResponse.json({ status: 503, title: "Service Unavailable" }, { status: 503 }),
		);
		renderRouteAt("/admin/settings");

		await holdSendsAgain(user);

		await screen.findByText("No new hold started");
		screen.getByRole("button", { name: "Hold sends again…" });
	});

	it("asks for a fresh sign-in before holding sends again", async () => {
		const user = userEvent.setup();
		serveBarrier({ "": lifted });
		serveBarrierChange("hold", () =>
			HttpResponse.json(
				{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
				{ status: 403 },
			),
		);
		renderRouteAt("/admin/settings");

		await holdSendsAgain(user);

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText("New hold started")).toBeNull();
	});

	it("lists the held sends one page at a time", async () => {
		const user = userEvent.setup();
		const reads = serveBarrier({
			"": heldBarrier([first], "next-page"),
			"next-page": heldBarrier([second]),
		});
		renderRouteAt("/admin/settings");

		await screen.findByRole("cell", { name: "Feedback on the work" }, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Show more sends" }));

		await screen.findByRole("cell", { name: "Slack reply" });
		expect(reads.map((url) => url.searchParams.get("cursor"))).toStrictEqual([null, "next-page"]);
		expect(reads.map((url) => url.searchParams.get("size"))).toStrictEqual(["50", "50"]);
		expect(screen.queryByRole("button", { name: "Show more sends" })).toBeNull();
	});

	it("stops the checks of the barrier it read, by the heldSince string as read, and reads it again", async () => {
		const user = userEvent.setup();
		const reads = serveBarrier({ "": heldBarrier([first]) });
		const bodies = serveBarrierChange("stop-checks", () =>
			HttpResponse.json({ stopped: 1, stillPending: 0 }),
		);
		renderRouteAt("/admin/settings");

		await stopTheChecks(user);

		await screen.findByText("Checks stopped");
		expect(bodies).toStrictEqual([{ heldSince: HELD_SINCE }]);
		await waitFor(() => expect(reads).toHaveLength(2));
	});

	it("says when a send was still on its way", async () => {
		const user = userEvent.setup();
		serveBarrier({ "": heldBarrier([first]) });
		serveBarrierChange("stop-checks", () => HttpResponse.json({ stopped: 0, stillPending: 1 }));
		renderRouteAt("/admin/settings");

		await stopTheChecks(user);

		await screen.findByText("1 send still waits for a check");
	});

	it("reads the barrier again when it changed after the read", async () => {
		const user = userEvent.setup();
		const reads = serveBarrier({ "": heldBarrier([first]) });
		serveBarrierChange("stop-checks", () =>
			HttpResponse.json(
				{ status: 409, title: "Conflict", detail: "The restore barrier changed. Read it again." },
				{ status: 409 },
			),
		);
		renderRouteAt("/admin/settings");

		await stopTheChecks(user);

		await screen.findByText("The held sends changed");
		await waitFor(() => expect(reads).toHaveLength(2));
	});

	it("says that nothing was stopped when the stop cannot be recorded", async () => {
		const user = userEvent.setup();
		serveBarrier({ "": heldBarrier([first]) });
		serveBarrierChange("stop-checks", () =>
			HttpResponse.json({ status: 503, title: "Service Unavailable" }, { status: 503 }),
		);
		renderRouteAt("/admin/settings");

		await stopTheChecks(user);

		await screen.findByText("Nothing was stopped");
	});

	it("asks for a fresh sign-in when the stop needs one", async () => {
		const user = userEvent.setup();
		serveBarrier({ "": heldBarrier([first]) });
		const bodies = serveBarrierChange("stop-checks", () =>
			HttpResponse.json(
				{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
				{ status: 403 },
			),
		);
		renderRouteAt("/admin/settings");

		await stopTheChecks(user);

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(bodies).toStrictEqual([{ heldSince: HELD_SINCE }]);
		expect(screen.queryByText("Checks stopped")).toBeNull();
	});
});

/** Answers each read with the state that the last change left. */
function serveAddress(initial: Wire<PublicAddress>) {
	const served = { address: initial, reads: 0 };
	server.use(
		http.get("*/admin/settings/public-address", () => {
			served.reads += 1;
			return HttpResponse.json(served.address);
		}),
	);
	return served;
}

async function answerDialog(open: string, title: string, confirm: string) {
	const user = userEvent.setup();
	await user.click(await screen.findByRole("button", { name: open }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog", { name: title });
	await user.click(within(dialog).getByRole("button", { name: confirm }));
}

const confirmTheMove = async () =>
	answerDialog("This server moved here…", "Did this server move here?", "Confirm the move");

describe("public address of this server", () => {
	const moved: Wire<PublicAddress> = {
		configuredAddress: "https://hephaestus.example.org",
		storedAddress: "https://old.example.org",
		state: "ADDRESS_CHANGED",
		etag: '"7"',
	};
	const allowed: Wire<PublicAddress> = {
		...moved,
		storedAddress: "https://hephaestus.example.org",
		confirmedAt: "2026-12-22T10:00:00Z",
		state: "ALLOWED",
		etag: '"8"',
	};

	it("names each Retry by what it loads when two reads fail", async () => {
		const user = userEvent.setup();
		const policy = servePolicy({ status: 503 });
		server.use(
			http.get(
				"*/admin/settings/public-address",
				() => HttpResponse.json({ status: 503, title: "Service Unavailable" }, { status: 503 }),
				{ once: true },
			),
			http.get("*/admin/settings/public-address", () => HttpResponse.json(moved)),
		);
		renderRouteAt("/admin/settings");

		await screen.findByRole(
			"button",
			{ name: "Retry (public activity setting)" },
			ROUTE_RENDER_WAIT,
		);
		await user.click(await screen.findByRole("button", { name: "Retry (public address)" }));

		await screen.findByRole("button", { name: "This server moved here…" });
		screen.getByRole("button", { name: "Retry (public activity setting)" });
		expect(policy.count).toBe(1);
	});

	it("confirms the address it read with the revision it read, and shows the answer", async () => {
		const served = serveAddress(moved);
		const writes: { ifMatch: string | null; body: unknown }[] = [];
		server.use(
			http.put("*/admin/settings/public-address", async ({ request }) => {
				writes.push({ ifMatch: request.headers.get("If-Match"), body: await request.json() });
				served.address = allowed;
				return HttpResponse.json(allowed);
			}),
		);
		renderRouteAt("/admin/settings");

		await confirmTheMove();

		await screen.findByText("Changes are allowed");
		await screen.findByRole("button", { name: "Hold changes again…" });
		expect(writes).toStrictEqual([
			{ ifMatch: '"7"', body: { address: "https://hephaestus.example.org" } },
		]);
	});

	it.each([409, 412])("reads the address again after the answer %i", async (status) => {
		const served = serveAddress(moved);
		server.use(
			http.put("*/admin/settings/public-address", () => {
				served.address = { ...moved, state: "HELD", etag: '"8"' };
				return HttpResponse.json({ status, title: "Changed" }, { status });
			}),
		);
		renderRouteAt("/admin/settings");

		await confirmTheMove();

		await screen.findByText("The instance settings changed");
		await screen.findByText("Changes are held");
		expect(served.reads).toBe(2);
	});

	it("holds changes again", async () => {
		const served = serveAddress(allowed);
		let holds = 0;
		server.use(
			http.post("*/admin/settings/public-address/hold", () => {
				holds += 1;
				served.address = { ...allowed, state: "HELD", etag: '"9"' };
				return HttpResponse.json(served.address);
			}),
		);
		renderRouteAt("/admin/settings");

		await answerDialog("Hold changes again…", "Hold changes again?", "Hold changes");

		await screen.findByText("New hold started");
		await screen.findByRole("button", { name: "Allow changes again…" });
		expect(holds).toBe(1);
	});

	it("asks for a fresh sign-in, and says when the change cannot be recorded", async () => {
		serveAddress(moved);
		const answers = [
			{ status: 503, title: "Service Unavailable" },
			{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
		];
		server.use(
			http.put("*/admin/settings/public-address", () => {
				const answer = answers.shift();
				return HttpResponse.json(answer, { status: answer?.status });
			}),
		);
		renderRouteAt("/admin/settings");

		await confirmTheMove();
		await screen.findByText("Nothing was confirmed");

		await confirmTheMove();
		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText("Changes are allowed")).toBeNull();
	});
});
