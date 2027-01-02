import { render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { openPull } from "@/domain/items/token-fixtures";
import { WorkRow } from "@/modules/context/queries/work/WorkRow";

const view = await vi.hoisted(async () => {
	const { deferred } = await import("@/test/async");
	return { asked: deferred(), answer: deferred() };
});

vi.mock(import("@/integrations/github/components/WorkSummary"), async () => {
	view.asked.resolve();
	await view.answer.promise;
	return { WorkSummary: () => <p>The view of the tool</p> };
});

const change = {
	id: "change-18",
	tool: "github",
	kind: openPull.kind,
	reference: openPull,
	labels: [],
	people: [],
};

describe("a row while the view of its tool loads", () => {
	it("keeps its plain summary, with one link to the work", async () => {
		render(<WorkRow item={change} itemLink={(id) => <a href={`#work-${id}`} />} />);
		await view.asked.promise;

		// React keeps the suspended content in the page with `display: none`, which only role queries skip.
		await waitFor(async () =>
			expect(
				screen
					.getAllByText(/Pull request/u)
					.filter((text) => text.closest('[style*="display: none"]') === null),
			).toHaveLength(1),
		);
		expect(screen.getAllByRole("link", { name: /Save the last stop/u })).toHaveLength(1);

		view.answer.resolve();
		await expect(screen.findByText("The view of the tool")).resolves.toBeDefined();
	});
});
