import { act, fireEvent, render, waitFor } from "@testing-library/react";
import { afterEach, assert, beforeEach, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";
import { type LivingFlame, startFlame } from "./flame/flame";
import { MOODS } from "./flame/moods";
import { HephaestusFlame } from "./HephaestusFlame";

vi.mock("./flame/flame", () => ({ startFlame: vi.fn<typeof startFlame>() }));

const living = {
	hold: vi.fn<LivingFlame["hold"]>(),
	setControls: vi.fn<LivingFlame["setControls"]>(),
	setView: vi.fn<LivingFlame["setView"]>(),
	setInteractive: vi.fn<LivingFlame["setInteractive"]>(),
	dispose: vi.fn<LivingFlame["dispose"]>(),
};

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
	vi.useRealTimers();
	vi.unstubAllGlobals();
	vi.clearAllMocks();
});

const still = (container: HTMLElement) => container.querySelector("img");
const isAlive = (container: HTMLElement) => still(container)?.className.includes("invisible");

it("puts the living flame in the place of the still picture", async () => {
	const { container, unmount } = render(<HephaestusFlame />);
	expect(isAlive(container)).toBe(false);
	await waitFor(() => expect(isAlive(container)).toBe(true));
	expect(living.hold).toHaveBeenLastCalledWith(false);
	unmount();
	expect(living.dispose).toHaveBeenCalledOnce();
});

it("rests within five seconds and moves again while a pointer is on it", async () => {
	const { container } = render(<HephaestusFlame />);
	await waitFor(() => expect(isAlive(container)).toBe(true));
	vi.useFakeTimers();
	const figure = container.firstElementChild;
	assert(figure);
	fireEvent.pointerEnter(figure);
	act(() => {
		vi.advanceTimersByTime(60_000);
	});
	expect(living.hold).toHaveBeenLastCalledWith(false);
	fireEvent.pointerLeave(figure);
	expect(living.hold).toHaveBeenLastCalledWith(false);
	act(() => {
		vi.advanceTimersByTime(5000);
	});
	expect(living.hold).toHaveBeenLastCalledWith(true);
});

it("wakes when the pointer moves anywhere on the page, only if it is interactive", async () => {
	const { container, rerender } = render(<HephaestusFlame interactive />);
	await waitFor(() => expect(isAlive(container)).toBe(true));
	vi.useFakeTimers();
	living.hold.mockClear();
	fireEvent.pointerMove(document.body);
	expect(living.hold).toHaveBeenLastCalledWith(false);
	act(() => {
		vi.advanceTimersByTime(5000);
	});
	expect(living.hold).toHaveBeenLastCalledWith(true);
	rerender(<HephaestusFlame />);
	living.hold.mockClear();
	fireEvent.pointerMove(document.body);
	expect(living.hold).not.toHaveBeenCalled();
});

it("rests by itself after the page opened", async () => {
	vi.useFakeTimers();
	const { container } = render(<HephaestusFlame />);
	await vi.waitFor(() => expect(isAlive(container)).toBe(true));
	act(() => {
		vi.advanceTimersByTime(4999);
	});
	expect(living.hold.mock.calls).toStrictEqual([[false], [true]]);
});

it("passes the view and the controls to the living flame", async () => {
	const { container, rerender } = render(<HephaestusFlame interactive />);
	await waitFor(() => expect(isAlive(container)).toBe(true));
	expect(living.setView).toHaveBeenLastCalledWith({ yaw: 0, pitch: 9.5 });
	expect(living.setInteractive).toHaveBeenLastCalledWith(true);
	living.setControls.mockClear();
	rerender(<HephaestusFlame yaw={90} pitch={30} />);
	expect(living.setView).toHaveBeenLastCalledWith({ yaw: 90, pitch: 30 });
	expect(living.setInteractive).toHaveBeenLastCalledWith(false);
	expect(living.setControls).not.toHaveBeenCalled();
	rerender(<HephaestusFlame yaw={90} wink={1} />);
	expect(living.setControls).toHaveBeenCalledWith({ ...MOODS.calm, wink: 1 });
	rerender(<HephaestusFlame />);
	expect(living.setView).toHaveBeenLastCalledWith({ yaw: 0, pitch: 9.5 });
	expect(living.setControls).toHaveBeenLastCalledWith(MOODS.calm);
});

it("brings the still picture back when the canvas is lost", async () => {
	const { container } = render(<HephaestusFlame />);
	await waitFor(() => expect(isAlive(container)).toBe(true));
	act(() => vi.mocked(startFlame).mock.lastCall?.[1].onLost());
	expect(isAlive(container)).toBe(false);
});

it("ends a flame that starts after the page has left", async () => {
	const start = deferred<LivingFlame>();
	vi.mocked(startFlame).mockReturnValue(start.promise);
	const { unmount } = render(<HephaestusFlame />);
	await waitFor(() => expect(startFlame).toHaveBeenCalledOnce());
	unmount();
	start.resolve(living);
	await waitFor(() => expect(living.dispose).toHaveBeenCalledOnce());
	expect(living.hold).not.toHaveBeenCalled();
});

it("keeps the still picture where the flame cannot start", async () => {
	const start = deferred<LivingFlame>();
	vi.mocked(startFlame).mockReturnValue(start.promise);
	const { container } = render(<HephaestusFlame />);
	await waitFor(() => expect(startFlame).toHaveBeenCalledOnce());
	await act(async () => start.reject(new Error("no graphics chip")));
	expect(isAlive(container)).toBe(false);
});

it("follows the setting for reduced motion", async () => {
	const change = setMotion(true);
	const { container } = render(<HephaestusFlame />);
	expect(startFlame).not.toHaveBeenCalled();
	act(() => change(false));
	await waitFor(() => expect(isAlive(container)).toBe(true));
	act(() => change(true));
	expect(living.dispose).toHaveBeenCalledOnce();
	expect(isAlive(container)).toBe(false);
});
