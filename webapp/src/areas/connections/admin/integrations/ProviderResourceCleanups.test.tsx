import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import type { ProviderResourceCleanup } from "@/api/types.gen";
import { deferred } from "@/test/async";
import { ProviderResourceCleanups } from "./ProviderResourceCleanups";

const cleanup: ProviderResourceCleanup = {
	id: "unresolved",
	identityHash: "a".repeat(64),
	kind: "OUTLINE",
	origin: "https://outline.example.test",
	resourceType: "SUBSCRIPTION",
	parentId: "",
	resourceId: "old-subscription",
	state: "AWAITING_CONFIRMATION",
	replacementInUse: false,
	createdAt: new Date("2026-11-13T00:00:00Z"),
	owners: [],
	release: "AVAILABLE",
};

describe("provider resource cleanup confirmation", () => {
	it("requires an explicit provider check before a release", async () => {
		const user = userEvent.setup();
		const release = deferred();
		const onRelease = vi.fn(async () => release.promise);
		render(
			<ProviderResourceCleanups
				state={{ status: "ready", cleanups: [cleanup] }}
				onRelease={onRelease}
			/>,
		);
		await user.click(screen.getByRole("button", { name: "Confirm removal" }));
		const dialog = screen.getByRole("dialog");
		expect(
			within(dialog).getByRole<HTMLButtonElement>("button", { name: "Release block" }).disabled,
		).toBe(true);
		await user.click(within(dialog).getByRole("checkbox"));
		const submit = within(dialog).getByRole("button", { name: "Release block" });
		await user.click(submit);
		expect(submit.getAttribute("aria-busy")).toBe("true");
		await user.keyboard("{Escape}");
		expect(screen.getByRole("dialog")).toBe(dialog);
		expect(onRelease).toHaveBeenCalledExactlyOnceWith(cleanup);
		release.resolve();
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});

	it("keeps the confirmation open when release is refused", async () => {
		const user = userEvent.setup();
		render(
			<ProviderResourceCleanups
				state={{ status: "ready", cleanups: [cleanup] }}
				onRelease={async () => {
					throw new Error("The identity changed.");
				}}
			/>,
		);
		await user.click(screen.getByRole("button", { name: "Confirm removal" }));
		await user.click(screen.getByRole("checkbox"));
		await user.click(screen.getByRole("button", { name: "Release block" }));
		await screen.findByText("We could not release this block");
		expect(screen.getByRole("dialog")).not.toBeNull();
	});

	it("removes an open action when the caller no longer has permission", async () => {
		const user = userEvent.setup();
		const onRelease = vi.fn(async () => undefined);
		const view = render(
			<ProviderResourceCleanups
				state={{ status: "ready", cleanups: [cleanup] }}
				onRelease={onRelease}
			/>,
		);
		await user.click(screen.getByRole("button", { name: "Confirm removal" }));
		view.rerender(
			<ProviderResourceCleanups
				state={{ status: "ready", cleanups: [{ ...cleanup, release: "INSTANCE_ADMIN_ONLY" }] }}
				onRelease={onRelease}
			/>,
		);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(screen.queryByRole("button", { name: "Confirm removal" })).toBeNull();
	});
});
