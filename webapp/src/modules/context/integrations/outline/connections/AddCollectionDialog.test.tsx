import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { expect, it, vi } from "vitest";

import type { AvailableCollection, IncludedCollection } from "@/api/types.gen";
import { deferred } from "@/test/async";

import { AddCollectionDialog } from "./AddCollectionDialog";

const product = { nativeId: "product", name: "Product" } satisfies AvailableCollection;

const included = {
	collectionId: "product",
	nativeId: "product",
	name: "Product",
	state: "importing",
	version: "1",
	can: ["pause", "end"],
} satisfies IncludedCollection["collection"];

function Harness({ onInclude }: { onInclude: () => Promise<readonly IncludedCollection[]> }) {
	const [open, setOpen] = useState(true);
	return (
		<AddCollectionDialog
			candidates={{ status: "ready", items: [product] }}
			open={open}
			onOpenChange={setOpen}
			onInclude={onInclude}
		/>
	);
}

async function beginRegistration() {
	const user = userEvent.setup();
	const registration = deferred<readonly IncludedCollection[]>();
	const { unmount } = render(<Harness onInclude={async () => registration.promise} />);
	await user.click(await screen.findByRole("option", { name: /Product/u }));
	await user.click(screen.getByRole("button", { name: "Add 1 collection" }));
	await screen.findByRole("button", { name: "Adding…" });
	return {
		registration,
		user,
		cleanup: unmount,
	};
}

it("keeps the pending batch open after Escape and closes when registration completes", async () => {
	const { registration, user, cleanup } = await beginRegistration();
	try {
		await user.keyboard("{Escape}");
		screen.getByRole("dialog");
		expect(screen.queryByRole("button", { name: "Close" })).toBeNull();
		expect(screen.getByRole("button", { name: "Cancel" }).hasAttribute("disabled")).toBe(true);
		registration.resolve([{ nativeId: "product", collection: included }]);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	} finally {
		registration.resolve([]);
		cleanup();
	}
});

it("allows dismissal again after registration fails", async () => {
	const { registration, user, cleanup } = await beginRegistration();
	try {
		registration.reject({ detail: "Registration failed" });
		await screen.findByText("Registration failed");
		expect(screen.getByRole("button", { name: "Close" }).hasAttribute("disabled")).toBe(false);
		await user.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	} finally {
		cleanup();
	}
});

it("rechecks the selected collections after a failed read", async () => {
	const user = userEvent.setup();
	const props = { open: true, onOpenChange: vi.fn(), onInclude: vi.fn() };
	const { rerender } = render(
		<AddCollectionDialog {...props} candidates={{ status: "ready", items: [product] }} />,
	);
	await user.click(await screen.findByRole("option", { name: /Product/u }));
	expect(screen.getByRole<HTMLButtonElement>("button", { name: "Add 1 collection" }).disabled).toBe(
		false,
	);

	const onRetry = vi.fn();
	rerender(
		<AddCollectionDialog
			{...props}
			candidates={{ status: "error", error: { status: 503 }, pending: false, onRetry }}
		/>,
	);
	expect(screen.getByRole<HTMLButtonElement>("button", { name: "Add collections" }).disabled).toBe(
		true,
	);
	await user.click(screen.getByRole("button", { name: "Retry" }));
	expect(onRetry).toHaveBeenCalledOnce();

	rerender(<AddCollectionDialog {...props} candidates={{ status: "ready", items: [] }} />);
	expect(screen.getByRole<HTMLButtonElement>("button", { name: "Add collections" }).disabled).toBe(
		true,
	);
	expect(props.onInclude).not.toHaveBeenCalled();
});
