import { act, fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { ToastHost } from "@/components/ui/ToastHost";
import { toast } from "@/lib/toast";

async function passTime(ms: number) {
	await act(async () => vi.advanceTimersByTimeAsync(ms));
}

describe("toast lifetime", () => {
	beforeEach(() => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
	});
	afterEach(() => {
		vi.useRealTimers();
	});

	it.each(["error", "warning"] as const)("keeps a %s until the reader closes it", async (tone) => {
		const user = userEvent.setup();
		render(<ToastHost />);
		act(() => {
			toast[tone]("We could not save the budget");
		});

		await passTime(60_000);
		screen.getByText("We could not save the budget");

		await user.click(screen.getByRole("button", { name: "Close message" }));
		await passTime(1000);
		expect(screen.queryByText("We could not save the budget")).toBeNull();
	});

	it.each(["success", "info"] as const)("keeps a %s for four seconds", async (tone) => {
		render(<ToastHost />);
		act(() => {
			toast[tone]("Budget saved");
		});

		await passTime(3900);
		screen.getByText("Budget saved");
		await passTime(500);
		expect(screen.queryByText("Budget saved")).toBeNull();
	});

	it.each(["error", "warning"] as const)(
		"keeps a message updated to %s until closed",
		async (type) => {
			const user = userEvent.setup();
			render(<ToastHost />);
			act(() => {
				const id = toast.info("Saving the budget");
				toast.update(id, { type, title: "We could not save the budget" });
			});

			await passTime(60_000);
			screen.getByText("We could not save the budget");
			await user.click(screen.getByRole("button", { name: "Close message" }));
			await passTime(1000);
			expect(screen.queryByText("We could not save the budget")).toBeNull();
		},
	);

	it("pauses the lifetime while a reader hovers or focuses a message", async () => {
		const user = userEvent.setup();
		render(<ToastHost />);
		act(() => {
			toast.info("Connection settings changed");
		});
		const region = screen.getByRole("region", { name: "Notifications" });
		const close = within(region).getByRole("button", { name: "Close message" });
		fireEvent.pointerEnter(region, { pointerType: "mouse" });
		await passTime(5000);
		within(region).getByText("Connection settings changed");

		// Only keyboard focus pauses a message. Focus from a click or a script does not.
		await user.tab();
		await user.tab();
		expect(document.activeElement).toBe(close);
		fireEvent.pointerLeave(region, { pointerType: "mouse" });
		await passTime(5000);
		within(region).getByText("Connection settings changed");

		act(() => close.blur());
		await passTime(4500);
		expect(within(region).queryByText("Connection settings changed")).toBeNull();
	});
});
