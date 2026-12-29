import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { PasskeySection } from "./PasskeySection";

const props = {
	supported: true,
	onRegister: vi.fn(),
	onVerify: vi.fn(),
	onProtection: vi.fn(),
	onRemove: vi.fn(),
	onCreateRecoveryCodes: vi.fn(),
	onRecover: vi.fn(),
};
const status = {
	assuranceEnforced: true,
	protectionEnabled: false,
	recoveryRequired: false,
	instanceAdminRequired: true,
	workspaceAdminRequired: false,
	verified: false,
	credentials: [{ id: "one", label: "Personal device" }],
};
const twoPasskeys = [
	{ id: "one", label: "Personal device" },
	{ id: "two", label: "Phone" },
];

/** A gated control stays focusable, so it reports `aria-disabled` rather than `disabled`. */
function unavailable(name: string): boolean {
	return screen.getByRole("button", { name }).getAttribute("aria-disabled") === "true";
}

/** The words a control's `aria-describedby` points at. */
function reasonOf(name: string): string {
	const ids = screen.getByRole("button", { name }).getAttribute("aria-describedby") ?? "";
	return ids
		.split(" ")
		.map((id) => document.getElementById(id)?.textContent ?? "")
		.join(" ");
}

describe("PasskeySection", () => {
	it("keeps the last credential and requires verification for protection changes", () => {
		render(<PasskeySection {...props} state={{ status: "ready", passkeys: status }} />);
		expect(unavailable("Remove Personal device")).toBe(true);
		expect(reasonOf("Remove Personal device")).toContain(
			"Confirm it’s you with one of your passkeys",
		);
		expect(
			screen
				.getByRole("switch", { name: "Personal admin protection" })
				.getAttribute("aria-disabled"),
		).toBe("true");
		expect(unavailable("Create new recovery codes")).toBe(true);
		expect(unavailable("Verify passkey")).toBe(false);
	});
	it("asks for a confirmation before a second passkey is added, and says why", async () => {
		render(<PasskeySection {...props} state={{ status: "ready", passkeys: status }} />);
		await userEvent.setup().click(screen.getByRole("button", { name: "Register passkey" }));
		expect(unavailable("Register passkey")).toBe(true);
		expect(props.onRegister).not.toHaveBeenCalled();
		expect(reasonOf("Register passkey")).toContain("Confirm it’s you with one of your passkeys");
		expect(reasonOf("Register passkey")).toContain(
			"turns on personal admin protection and signs you out of your other sessions",
		);
	});
	it("adds a first passkey without a confirmation, also during recovery", async () => {
		render(
			<PasskeySection
				{...props}
				state={{
					status: "ready",
					passkeys: { ...status, recoveryRequired: true, credentials: [] },
				}}
			/>,
		);
		expect(screen.queryByRole("button", { name: "Verify passkey" })).toBeNull();
		await userEvent.setup().click(screen.getByRole("button", { name: "Register passkey" }));
		expect(props.onRegister).toHaveBeenCalledWith("");
	});
	it("names each confirmed change by what it does", async () => {
		const user = userEvent.setup();
		render(
			<PasskeySection
				{...props}
				state={{
					status: "ready",
					passkeys: { ...status, verified: true, credentials: twoPasskeys },
				}}
			/>,
		);
		expect(screen.queryByRole("button", { name: "Verify passkey" })).toBeNull();
		expect(unavailable("Register passkey")).toBe(false);
		await user.click(screen.getByRole("button", { name: "Remove Phone" }));
		await user.click(await screen.findByRole("button", { name: "Remove passkey" }));
		expect(props.onRemove).toHaveBeenCalledWith("two");
		await user.click(screen.getByRole("button", { name: "Create new recovery codes" }));
		await user.click(await screen.findByRole("button", { name: "Create codes" }));
		expect(props.onCreateRecoveryCodes).toHaveBeenCalledOnce();
	});
	it("keeps the last passkey while personal admin protection is on, and says how to remove it", async () => {
		const onRemove = vi.fn();
		render(
			<PasskeySection
				{...props}
				onRemove={onRemove}
				state={{
					status: "ready",
					passkeys: { ...status, protectionEnabled: true, verified: true },
				}}
			/>,
		);
		expect(unavailable("Remove Personal device")).toBe(true);
		expect(reasonOf("Remove Personal device")).toContain(
			"Turn off personal admin protection before you remove your last passkey.",
		);
		await userEvent.setup().click(screen.getByRole("button", { name: "Remove Personal device" }));
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(onRemove).not.toHaveBeenCalled();
	});
	it("keeps the last passkey while recovery is active", async () => {
		render(
			<PasskeySection
				{...props}
				state={{ status: "ready", passkeys: { ...status, recoveryRequired: true, verified: true } }}
			/>,
		);
		expect(unavailable("Remove Personal device")).toBe(true);
		expect(reasonOf("Remove Personal device")).toContain("Recovery is active.");
		await userEvent.setup().click(screen.getByRole("button", { name: "Recover passkeys" }));
		expect(screen.getByLabelText("Recovery code")).toBeInstanceOf(HTMLInputElement);
	});
	it("removes the last passkey only after a confirmation that says what stops working", async () => {
		const user = userEvent.setup();
		const onRemove = vi.fn();
		render(
			<PasskeySection
				{...props}
				onRemove={onRemove}
				state={{ status: "ready", passkeys: { ...status, verified: true } }}
			/>,
		);
		expect(unavailable("Remove Personal device")).toBe(false);

		await user.click(screen.getByRole("button", { name: "Remove Personal device" }));
		const dialog = await screen.findByRole("alertdialog");
		expect(dialog.textContent).toContain("This is your last passkey.");
		expect(dialog.textContent).toContain("recovery codes");
		expect(dialog.textContent).toContain("until you add and verify a new one");
		await user.click(screen.getByRole("button", { name: "Cancel" }));
		expect(onRemove).not.toHaveBeenCalled();

		await user.click(screen.getByRole("button", { name: "Remove Personal device" }));
		await user.click(await screen.findByRole("button", { name: "Remove last passkey" }));
		expect(onRemove).toHaveBeenCalledExactlyOnceWith("one");
	});
	it("states that recovery does not restore admin access", () => {
		render(
			<PasskeySection
				{...props}
				state={{
					status: "ready",
					passkeys: { ...status, recoveryRequired: true, credentials: [] },
				}}
			/>,
		);
		expect(screen.getByText(/Recovery is active/u).getAttribute("role")).toBe("alert");
	});
	it("shows a retry control when settings cannot load", () => {
		render(
			<PasskeySection
				{...props}
				state={{
					status: "error",
					error: { status: 503, detail: "Could not load passkeys." },
					pending: false,
					onRetry: vi.fn(),
				}}
			/>,
		);
		expect(screen.getByRole("alert").textContent).toContain("Could not load passkeys.");
		const retry = screen.getByRole<HTMLButtonElement>("button", { name: "Retry (passkeys)" });
		expect(retry.textContent).toBe("Retry");
		expect(retry.disabled).toBe(false);
	});
	it("does not permit enrollment in an unsupported browser", async () => {
		render(
			<PasskeySection
				{...props}
				supported={false}
				state={{ status: "ready", passkeys: { ...status, credentials: [] } }}
			/>,
		);
		await userEvent.setup().type(screen.getByLabelText("Passkey name"), "Device");
		expect(unavailable("Register passkey")).toBe(true);
		expect(screen.getByText(/This browser cannot use passkeys/u).getAttribute("role")).toBe(
			"alert",
		);
	});
	it("allows settings changes without claiming verification when deployment assurance is disabled", () => {
		render(
			<PasskeySection
				{...props}
				state={{
					status: "ready",
					passkeys: { ...status, assuranceEnforced: false, protectionEnabled: true },
				}}
			/>,
		);
		expect(screen.queryByRole("button", { name: "Verify passkey" })).toBeNull();
		expect(screen.queryByText("Recently confirmed.")).toBeNull();
		expect(unavailable("Register passkey")).toBe(false);
		expect(unavailable("Create new recovery codes")).toBe(false);
		expect(
			screen
				.getByRole("switch", { name: "Personal admin protection" })
				.getAttribute("aria-disabled"),
		).not.toBe("true");
		expect(screen.getByText(/Your preference is saved/u).textContent).toContain(
			"checks are disabled",
		);
	});

	it("describes actual removal and recovery effects without inventing a disabled admin lock", async () => {
		const user = userEvent.setup();
		render(
			<PasskeySection
				{...props}
				state={{ status: "ready", passkeys: { ...status, assuranceEnforced: false } }}
			/>,
		);
		await user.click(screen.getByRole("button", { name: "Remove Personal device" }));
		let dialog = await screen.findByRole("alertdialog");
		expect(dialog.textContent).toContain("deletes your recovery codes");
		expect(dialog.textContent).toContain("other sessions");
		expect(dialog.textContent).not.toContain("locked");
		expect(dialog.textContent).not.toContain("verify");
		await user.click(screen.getByRole("button", { name: "Cancel" }));
		await user.click(screen.getByRole("button", { name: "Recover passkeys" }));
		await user.type(screen.getByLabelText("Recovery code"), "test-recovery");
		await user.click(screen.getByRole("button", { name: "Start recovery" }));
		dialog = await screen.findByRole("alertdialog");
		expect(dialog.textContent).toContain("removes all passkeys and ends your other sessions");
		expect(dialog.textContent).not.toContain("blocked");
	});
});
