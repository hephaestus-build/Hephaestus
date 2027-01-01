import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";

import type { ProductFeedbackDestinations } from "@/api/types.gen";

import { AdminProductFeedbackDestinationsCard } from "./AdminProductFeedbackDestinationsCard";

function cardWith(privateCheck: ProductFeedbackDestinations["privateCheck"]) {
	const destinations = {
		publicRepository: "acme/product",
		privateRepository: "acme/reports",
		dailyDraftLimit: 50,
		paused: false,
		noticeVersion: 1,
		publicCheck: "INSTALLED",
		privateCheck,
		draftsToday: 0,
		reportsToMove: 0,
		reportIdsToMove: [],
		needsAction: 0,
	} satisfies ProductFeedbackDestinations;
	return (
		<AdminProductFeedbackDestinationsCard
			state={{ status: "ready", destinations, models: [], pending: false, onSave: vi.fn() }}
		/>
	);
}

function isAccepted() {
	return screen
		.getByRole("checkbox", { name: "Use this different repository" })
		.getAttribute("aria-checked");
}

it("asks again when a further repository takes the name", async () => {
	const user = userEvent.setup();
	const { rerender } = render(cardWith("ANOTHER_REPOSITORY"));
	await user.click(screen.getByRole("checkbox", { name: "Use this different repository" }));
	expect(isAccepted()).toBe("true");

	rerender(cardWith("INSTALLED"));
	rerender(cardWith("ANOTHER_REPOSITORY"));

	expect(isAccepted()).toBe("false");
});
