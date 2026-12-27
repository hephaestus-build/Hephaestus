import { act, waitFor } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import {
	focusSwitchHistory,
	isFocusSwitchStep,
} from "@/areas/reviews/practice-focus/practice-focus";
import { renderDetailStack } from "@/test/detail-stack-harness";

import type { DetailStackOptions } from "@/components/patterns/details/drawer/use-detail-stack";
import { deferred } from "@/test/async";

const PRACTICE = { kind: "practice", id: "p" };

/** The switch's own step, as `usePracticeFocusSwitch` writes it over the page it left. */
async function switchedTo(options: DetailStackOptions) {
	const setup = await renderDetailStack(options);
	const before = setup.index();
	await act(async () =>
		setup.router.navigate({
			to: ".",
			search: { detail: ["group:a"] },
			...focusSwitchHistory({}),
		}),
	);
	return { ...setup, before, step: setup.index() };
}

describe("after a switch from the other page opened a group", () => {
	it("closes a level over it and the group by going back, then rewriting the step", async () => {
		const { router, controls, stack, index, before, step } = await switchedTo({
			replaceOnClose: isFocusSwitchStep,
		});
		await act(async () => controls().push([PRACTICE]));
		expect(stack()).toStrictEqual(["group:a", "practice:p"]);

		// A press outside closes both levels, one of them pushed by this visit.
		act(() => controls().close(0));
		await waitFor(() => expect(stack()).toStrictEqual([]));
		expect(index()).toBe(step);

		// Back leaves for the page the switch came from instead of opening the levels again.
		act(() => router.history.back());
		await waitFor(() => expect(index()).toBe(before));
		expect(stack()).toStrictEqual([]);
	});

	it("still closes the group alone by rewriting the step", async () => {
		const { controls, stack, index, step } = await switchedTo({
			replaceOnClose: isFocusSwitchStep,
		});
		act(() => controls().close(0));
		await waitFor(() => expect(stack()).toStrictEqual([]));
		expect(index()).toBe(step);
	});

	it("writes nothing when a blocker keeps the reader on the level", async () => {
		const { router, controls, stack, index } = await switchedTo({
			replaceOnClose: isFocusSwitchStep,
		});
		await act(async () => controls().push([PRACTICE]));
		const before = { stack: stack(), index: index() };
		// As the browser history does on a refused back step: it stays on the entry and still
		// tells the router, which resolves the same location again.
		router.history.go = () => router.history.notify({ type: "GO", index: -1 });

		await act(async () => {
			controls().close(0);
			const elapsed2 = deferred();
			// oxlint-disable-next-line no-restricted-globals -- proves that the close does not change the stack
			setTimeout(elapsed2.resolve, 50);
			await elapsed2.promise;
		});
		expect(stack()).toStrictEqual(before.stack);
		expect(index()).toBe(before.index);
	});

	it("adds an entry for the rest where the page does not rewrite the step", async () => {
		const { controls, stack, index, step } = await switchedTo({});
		await act(async () => controls().push([PRACTICE]));
		act(() => controls().close(0));
		await waitFor(() => expect(stack()).toStrictEqual([]));
		// Back over the pushed level first, so only the group's close is a new entry.
		expect(index()).toBe(step + 1);
	});
});
