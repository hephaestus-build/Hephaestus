import { type RefObject, useEffect } from "react";

/** Pixels at which the glance is at its widest. */
const REACH = 420;

function clamp(value: number): number {
	return Math.max(-1, Math.min(1, value));
}

/**
 * Hephaestus looks where the pointer is. It writes two custom properties and renders nothing, so a
 * moving pointer costs no React work. A touch screen and a reader who wants less motion get the
 * figure's own glance.
 */
export function useGaze(ref: RefObject<HTMLElement | null>, follows: boolean) {
	useEffect(() => {
		const figure = ref.current;
		const wanted = window.matchMedia(
			"(hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference)",
		);
		if (figure === null || !follows || !wanted.matches) {
			return;
		}
		let frame = 0;
		const look = (event: PointerEvent) => {
			cancelAnimationFrame(frame);
			frame = requestAnimationFrame(() => {
				const { left, top, width, height } = figure.getBoundingClientRect();
				const x = clamp((event.clientX - left - width / 2) / REACH);
				const y = clamp((event.clientY - top - height / 2) / REACH);
				figure.style.setProperty("--look-x", x.toFixed(2));
				figure.style.setProperty("--look-y", y.toFixed(2));
			});
		};
		window.addEventListener("pointermove", look, { passive: true });
		return () => {
			cancelAnimationFrame(frame);
			window.removeEventListener("pointermove", look);
		};
	}, [ref, follows]);
}
