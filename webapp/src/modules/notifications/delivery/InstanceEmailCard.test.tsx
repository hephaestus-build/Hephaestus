import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import { InstanceEmailCard, type InstanceEmailState } from "./InstanceEmailCard";

afterEach(() => {
	cleanup();
	vi.useRealTimers();
});

const READY = {
	status: "ready",
	email: { configured: true, waitingForRetry: 0 },
} satisfies InstanceEmailState;

const spinner = (button: HTMLElement) => button.querySelector("[data-slot=spinner]");

describe("test email loading feedback", () => {
	it("keeps an admin in the recipient field while a submit by keyboard is sent once", async () => {
		const user = userEvent.setup();
		const onSendTest = vi.fn();
		const { rerender } = render(
			<InstanceEmailCard state={READY} pending={false} onSendTest={onSendTest} />,
		);
		await user.tab();
		const recipient = screen.getByRole("textbox", { name: "Recipient" });
		expect(document.activeElement).toBe(recipient);
		await user.keyboard("ops@example.org{Enter}");
		rerender(<InstanceEmailCard state={READY} pending onSendTest={onSendTest} />);
		// A browser takes the focus from a field that becomes disabled. jsdom does not.
		expect(recipient).toHaveProperty("disabled", false);
		await user.keyboard("x{Enter}");
		expect(recipient).toHaveProperty("value", "ops@example.org");
		expect(onSendTest).toHaveBeenCalledExactlyOnceWith("ops@example.org");
	});

	it("says Sending… and ignores a press at once, with no spinner for a fast request", async () => {
		vi.useFakeTimers();
		const onSendTest = vi.fn();
		const { rerender } = render(
			<InstanceEmailCard state={READY} pending={false} onSendTest={onSendTest} />,
		);

		rerender(<InstanceEmailCard state={READY} pending onSendTest={onSendTest} />);
		const sending = screen.getByRole("button", { name: "Sending…" });
		expect(sending.getAttribute("aria-disabled")).toBe("true");
		fireEvent.click(sending);
		expect(onSendTest).not.toHaveBeenCalled();

		await act(async () => vi.advanceTimersByTimeAsync(999));
		expect(spinner(sending)).toBeNull();
		rerender(<InstanceEmailCard state={READY} pending={false} onSendTest={onSendTest} />);
		const send = screen.getByRole("button", { name: "Send test email" });
		expect(send.getAttribute("aria-disabled")).toBeNull();

		await act(async () => vi.advanceTimersByTimeAsync(1000));
		expect(spinner(send)).toBeNull();
	});

	it("shows the spinner after a second for a slow request, and sends again once it settles", async () => {
		vi.useFakeTimers();
		const onSendTest = vi.fn();
		const { rerender } = render(
			<InstanceEmailCard state={READY} pending={false} onSendTest={onSendTest} />,
		);

		rerender(<InstanceEmailCard state={READY} pending onSendTest={onSendTest} />);
		await act(async () => vi.advanceTimersByTimeAsync(999));
		const sending = screen.getByRole("button", { name: "Sending…" });
		expect(spinner(sending)).toBeNull();
		await act(async () => vi.advanceTimersByTimeAsync(1));
		expect(spinner(sending)).not.toBeNull();

		rerender(<InstanceEmailCard state={READY} pending={false} onSendTest={onSendTest} />);
		await act(async () => vi.advanceTimersByTimeAsync(500));
		const send = screen.getByRole("button", { name: "Send test email" });
		expect(spinner(send)).toBeNull();
		fireEvent.click(send);
		expect(onSendTest).toHaveBeenCalledExactlyOnceWith(undefined);
	});
});
