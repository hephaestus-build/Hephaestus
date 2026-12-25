import { render, screen } from "@testing-library/react";
import { lazy, Suspense } from "react";
import { expect, it } from "vitest";

import { deferred } from "@/test/async";
import { hasPendingSuspense } from "@/test/pending-suspense";

it("sees a late part whose fallback shows nothing, until the part is on the page", async () => {
	const code = deferred();
	const Late = lazy(async () => {
		await code.promise;
		return { default: () => <button type="button">Late</button> };
	});
	const page = (
		<main>
			<h1>Page</h1>
			<section>
				<Suspense fallback={null}>
					<Late />
				</Suspense>
			</section>
		</main>
	);
	const { rerender } = render(page);
	expect(hasPendingSuspense()).toBe(true);
	// The render makes the root's other fiber the current one.
	rerender(page);
	expect(hasPendingSuspense()).toBe(true);

	code.resolve();
	await screen.findByRole("button", { name: "Late" });
	expect(hasPendingSuspense()).toBe(false);
});

it("sees nothing pending on a page without late parts", () => {
	render(
		<Suspense fallback={null}>
			<h1>Page</h1>
		</Suspense>,
	);
	expect(hasPendingSuspense()).toBe(false);
});
