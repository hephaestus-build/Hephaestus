import { act, render, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";
import { type LivingFlame, startFlame } from "./flame/flame";
import { HephaestusFlame } from "./HephaestusFlame";

vi.mock("./flame/flame", () => ({ startFlame: vi.fn<typeof startFlame>() }));

const living = { hold: vi.fn<LivingFlame["hold"]>(), dispose: vi.fn<LivingFlame["dispose"]>() };

function setMotion(reduced: boolean) {
	const query = Object.assign(new EventTarget(), { matches: reduced });
	vi.stubGlobal("matchMedia", () => query);
	return (matches: boolean) => {
		query.matches = matches;
		query.dispatchEvent(new Event("change"));
	};
}

beforeEach(() => {
	setMotion(false);
	vi.stubGlobal("requestIdleCallback", (run: () => void) => run());
	vi.stubGlobal(
		"IntersectionObserver",
		class {
			readonly see: (entries: { isIntersecting: boolean }[]) => void;
			constructor(see: (entries: { isIntersecting: boolean }[]) => void) {
				this.see = see;
			}
			observe() {
				this.see([{ isIntersecting: true }]);
			}
			disconnect = vi.fn<() => void>();
		},
	);
	vi.mocked(startFlame).mockResolvedValue(living);
});
afterEach(() => {
	vi.unstubAllGlobals();
	vi.clearAllMocks();
});

const still = (container: HTMLElement) => container.querySelector("img");

it("puts the living flame in the place of the still picture", async () => {
	const onMovingChange = vi.fn<(canMove: boolean) => void>();
	const { container, unmount } = render(<HephaestusFlame onMovingChange={onMovingChange} />);
	expect(still(container)?.className).not.toContain("invisible");
	await waitFor(() => expect(onMovingChange).toHaveBeenCalledWith(true));
	expect(still(container)?.className).toContain("invisible");
	expect(living.hold).toHaveBeenLastCalledWith(false);
	unmount();
	expect(living.dispose).toHaveBeenCalledOnce();
});

it("holds the movement while it is paused", async () => {
	const { rerender } = render(<HephaestusFlame paused />);
	await waitFor(() => expect(living.hold).toHaveBeenLastCalledWith(true));
	rerender(<HephaestusFlame />);
	expect(living.hold).toHaveBeenLastCalledWith(false);
});

it("brings the still picture back when the canvas is lost", async () => {
	const onMovingChange = vi.fn<(canMove: boolean) => void>();
	const { container } = render(<HephaestusFlame onMovingChange={onMovingChange} />);
	await waitFor(() => expect(onMovingChange).toHaveBeenCalledWith(true));
	act(() => vi.mocked(startFlame).mock.lastCall?.[1].onLost());
	expect(onMovingChange).toHaveBeenLastCalledWith(false);
	expect(still(container)?.className).not.toContain("invisible");
});

it("ends a flame that starts after the page has left", async () => {
	const start = deferred<LivingFlame>();
	vi.mocked(startFlame).mockReturnValue(start.promise);
	const onMovingChange = vi.fn<(canMove: boolean) => void>();
	const { unmount } = render(<HephaestusFlame onMovingChange={onMovingChange} />);
	await waitFor(() => expect(startFlame).toHaveBeenCalledOnce());
	unmount();
	start.resolve(living);
	await waitFor(() => expect(living.dispose).toHaveBeenCalledOnce());
	expect(onMovingChange).not.toHaveBeenCalled();
});

it("keeps the still picture where the flame cannot start", async () => {
	const start = deferred<LivingFlame>();
	vi.mocked(startFlame).mockReturnValue(start.promise);
	const onMovingChange = vi.fn<(canMove: boolean) => void>();
	const { container } = render(<HephaestusFlame onMovingChange={onMovingChange} />);
	await waitFor(() => expect(startFlame).toHaveBeenCalledOnce());
	await act(async () => start.reject(new Error("no graphics chip")));
	expect(onMovingChange).not.toHaveBeenCalled();
	expect(still(container)?.className).not.toContain("invisible");
});

it("follows the setting for reduced motion", async () => {
	const change = setMotion(true);
	const onMovingChange = vi.fn<(canMove: boolean) => void>();
	render(<HephaestusFlame onMovingChange={onMovingChange} />);
	expect(startFlame).not.toHaveBeenCalled();
	act(() => change(false));
	await waitFor(() => expect(onMovingChange).toHaveBeenLastCalledWith(true));
	act(() => change(true));
	expect(living.dispose).toHaveBeenCalledOnce();
	expect(onMovingChange).toHaveBeenLastCalledWith(false);
});
