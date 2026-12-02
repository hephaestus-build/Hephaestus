import { act, render, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { ToastHost } from "@/components/ui/ToastHost";
import { toast } from "@/lib/toast";

describe("toast announcements", () => {
	it.each([
		{ tone: "error", role: "alert", priority: "assertive" },
		{ tone: "warning", role: "status", priority: "polite" },
		{ tone: "info", role: "status", priority: "polite" },
		{ tone: "success", role: "status", priority: "polite" },
	] as const)("announces $tone with $priority priority", async ({ tone, role, priority }) => {
		render(<ToastHost />);
		const live = screen.getByRole(role);
		expect(live.getAttribute("aria-live")).toBe(priority);
		expect(live.textContent).toBe("");

		act(() => {
			toast[tone]("Practice settings changed", { description: "In workspace Acme." });
		});

		const notifications = within(screen.getByRole("region", { name: "Notifications" }));
		notifications.getByText("Practice settings changed");
		expect(notifications.queryByRole(role)).toBeNull();
		await waitFor(() => {
			expect(screen.getByRole(role)).toBe(live);
			expect(live.textContent).toBe("Practice settings changed. In workspace Acme.");
		});
	});
});
