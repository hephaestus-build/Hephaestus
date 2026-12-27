import { render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { LoadMore, type LoadMoreProps } from "./LoadMore";

type Report = (entries: Pick<IntersectionObserverEntry, "target" | "isIntersecting">[]) => void;

/** An `IntersectionObserver` that reports every element it observes as in view, at once. */
class InViewObserver {
	readonly #report: Report;

	constructor(report: Report) {
		this.#report = report;
	}

	observe(target: Element) {
		this.#report([{ target, isIntersecting: true }]);
	}

	unobserve = vi.fn();
	disconnect = vi.fn();
}

function end(props: Partial<LoadMoreProps>) {
	return (
		<LoadMore
			hasMore
			isLoadingMore={false}
			onLoadMore={vi.fn()}
			items="earlier reviews"
			{...props}
		/>
	);
}

describe("LoadMore", () => {
	afterEach(() => {
		vi.unstubAllGlobals();
	});

	it("asks for the next page once a refresh that held it back ends", () => {
		vi.stubGlobal("IntersectionObserver", InViewObserver);
		const onLoadMore = vi.fn();

		const { rerender } = render(end({ isRefreshing: true, onLoadMore }));
		expect(onLoadMore).not.toHaveBeenCalled();

		rerender(end({ isRefreshing: false, onLoadMore }));
		expect(onLoadMore).toHaveBeenCalledOnce();
	});

	it("adds no placeholder while loading, since the list draws its own", () => {
		vi.stubGlobal("IntersectionObserver", InViewObserver);
		const { container } = render(end({ isLoadingMore: true }));
		// Only the press stays: a placeholder here would stand outside the list, under its rows.
		expect(container.querySelector("[aria-hidden]")).toBeNull();
		screen.getByRole("button", { name: "Loading…" });
	});

	it("keeps focus at the end of the list when the last page removes the press", async () => {
		vi.stubGlobal("IntersectionObserver", InViewObserver);
		const { container, rerender } = render(end({ isLoadingMore: true }));
		const press = screen.getByRole("button", { name: "Loading…" });
		press.focus();

		rerender(end({ hasMore: false }));

		expect(screen.queryByRole("button")).toBeNull();
		await waitFor(() => expect(document.activeElement).toBe(container.firstElementChild));
	});

	it("moves focus to the end of the list when a retried page arrives as the last one", async () => {
		vi.stubGlobal("IntersectionObserver", InViewObserver);
		const { container, rerender } = render(
			end({ loadMoreError: new Error("offline"), isLoadingMore: true }),
		);
		screen.getByRole("button", { name: "Retrying…" }).focus();

		rerender(end({ hasMore: false }));

		expect(screen.queryByRole("alert")).toBeNull();
		await waitFor(() => expect(document.activeElement).toBe(container.firstElementChild));
	});

	it("waits for a press in view when content follows the list", () => {
		vi.stubGlobal("IntersectionObserver", InViewObserver);
		const onLoadMore = vi.fn();
		render(end({ loadOnPress: true, onLoadMore }));
		expect(onLoadMore).not.toHaveBeenCalled();

		screen.getByRole("button", { name: "Show earlier reviews" }).click();
		expect(onLoadMore).toHaveBeenCalledOnce();
	});
});
