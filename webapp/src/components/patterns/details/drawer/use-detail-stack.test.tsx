import { act, waitFor } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { deferred } from "@/test/async";
import { renderDetailStack } from "@/test/detail-stack-harness";

const GROUP = { kind: "group", id: "a" };
const PRACTICE = { kind: "practice", id: "p" };

describe("useDetailStack", () => {
	it("closes pushed levels by going back, so Back afterwards opens none of them again", async () => {
		const { controls, stack, index } = await renderDetailStack();
		const start = index();
		await act(async () => controls().push([GROUP, PRACTICE]));
		expect(stack()).toStrictEqual(["group:a", "practice:p"]);

		act(() => controls().close(0));
		await waitFor(() => expect(stack()).toStrictEqual([]));
		// Back to the entry the page started on, not a new entry over the two pushed ones.
		expect(index()).toBe(start);
	});

	it("closes against the stack in the address, not the one of the render that made it", async () => {
		const { router, controls, stack } = await renderDetailStack();
		await act(async () => controls().push([GROUP, PRACTICE]));
		const stale = controls();
		// The reader dismisses the practice while a request of that level is still running.
		act(() => router.history.back());
		await waitFor(() => expect(stack()).toStrictEqual(["group:a"]));

		// The request ends and closes its level: the group the reader is still in stays open.
		await act(async () => {
			stale.close(1);
			const elapsed = deferred();
			// oxlint-disable-next-line no-restricted-globals -- proves that the late close leaves the open level alone
			setTimeout(elapsed.resolve, 50);
			await elapsed.promise;
		});
		expect(stack()).toStrictEqual(["group:a"]);
	});

	it("does not count a level already open as a push", async () => {
		const { router, controls, stack } = await renderDetailStack();
		await act(async () => controls().push([GROUP]));
		await act(async () => controls().push([GROUP, PRACTICE]));
		expect(stack()).toStrictEqual(["group:a", "practice:p"]);
		expect(router.state.location.state).toMatchObject({ detailPush: true, detailPushes: 2 });
	});
});
