import { cn } from "cn";
import { useEffect, useEffectEvent, useRef, useState } from "react";

import stillUrl from "@/brand/hephaestus.webp";
import type { LivingFlame } from "./flame/flame";
import { type FlameControls, type FlameMood, controlsOf } from "./flame/moods";
import { replaceStill } from "./flame/replace-still";
import { FRONT_VIEW } from "./flame/view";
import styles from "./HephaestusFlame.module.css";

export interface HephaestusFlameProps extends Partial<FlameControls> {
	/** Sets the expression, posture and fire. Each control overrides one part of the mood. */
	mood?: FlameMood;
	/** Turns the flame: the camera goes round it by this many degrees. 0 is the front. */
	yaw?: number;
	/** How far the camera looks down on the flame, in degrees, from -15 to 45. */
	pitch?: number;
	/**
	 * Lets the reader play with the living flame. The eyes follow the pointer anywhere on the page.
	 * A press squashes the body. Drag to bend it and release to lift a small flame. It takes no focus
	 * and tells nothing, so a page that sets it loses nothing for a reader without a pointer.
	 */
	interactive?: boolean;
	/** Turns the figure round, so that it looks at what stands to its left. Set it once. */
	mirrored?: boolean;
	/** The width of the figure. Its height follows. */
	className?: string;
}

/** Movement that starts by itself and has no button to stop it ends within five seconds (WCAG 2.2.2). */
const OPENING = 4500;
/** Time for the small flame of a tap to rise after the pointer left. */
const AFTERGLOW = 2500;
/** Time for the eyes and the fire to settle after the pointer moved elsewhere on the page. */
const WATCHING = 2500;

/**
 * Hephaestus, large and alive: a calm flame that rises.
 *
 * **Use it** only where Hephaestus speaks or is introduced, such as the About page and sign-in.
 * **Not for** a header, a row or a button: use `HephaestusMark`. Not for a loading state: use `Skeleton` or `Spinner`.
 *
 * The still picture shows at once. When the page is idle and the flame is on the screen, the living one
 * takes its place. It moves for a moment, then rests, and moves again while a pointer or a finger is on it.
 * An interactive one also moves while the pointer moves anywhere on the page.
 * The picture stays with reduced motion and on a machine that cannot draw the flame.
 * The still picture shows the front, so `yaw` and `pitch` change only the living flame.
 */
export function HephaestusFlame({
	mood = "calm",
	yaw = FRONT_VIEW.yaw,
	pitch = FRONT_VIEW.pitch,
	interactive = false,
	mirrored = false,
	className,
	...overrides
}: HephaestusFlameProps) {
	const host = useRef<HTMLDivElement>(null);
	const flame = useRef<LivingFlame>(undefined);
	const [moves, setMoves] = useState(false);
	const isPointedAt = useRef(false);
	const rest = useRef<number>(undefined);
	const controls = controlsOf(mood, overrides);
	const move = (duration: number) => {
		window.clearTimeout(rest.current);
		flame.current?.hold(false);
		if (!isPointedAt.current) {
			rest.current = window.setTimeout(() => flame.current?.hold(true), duration);
		}
	};
	const show = useEffectEvent((next: LivingFlame | undefined) => {
		flame.current = next;
		next?.setControls(controls);
		next?.setView({ yaw, pitch });
		next?.setInteractive(interactive);
		setMoves(next !== undefined);
		if (next !== undefined) {
			move(OPENING);
		}
	});

	useEffect(
		() =>
			host.current === null
				? undefined
				: replaceStill(host.current, {
						className: styles.picture,
						mirrored,
						onChange: (next) => show(next),
					}),
		[mirrored],
	);

	useEffect(() => () => window.clearTimeout(rest.current), []);

	// A resting frame can be halfway through a reaction. Turning the camera
	// must not reset that expression to its target.
	const {
		gaze: { x, y },
		eyeOpenness,
		squint,
		wink,
		tilt,
		lean,
		stretch,
		warmth,
		speed,
		embers,
		attention,
	} = controls;
	useEffect(() => {
		flame.current?.setControls({
			gaze: { x, y },
			eyeOpenness,
			squint,
			wink,
			tilt,
			lean,
			stretch,
			warmth,
			speed,
			embers,
			attention,
		});
	}, [x, y, eyeOpenness, squint, wink, tilt, lean, stretch, warmth, speed, embers, attention]);

	useEffect(() => {
		flame.current?.setView({ yaw, pitch });
	}, [yaw, pitch]);

	useEffect(() => {
		flame.current?.setInteractive(interactive);
	}, [interactive]);

	const watch = useEffectEvent(() => move(WATCHING));
	useEffect(() => {
		if (!interactive) {
			return;
		}
		const follow = () => watch();
		window.addEventListener("pointermove", follow, { passive: true });
		return () => window.removeEventListener("pointermove", follow);
	}, [interactive]);

	return (
		<div
			ref={host}
			aria-hidden="true"
			className={cn(
				"relative aspect-square",
				interactive && "select-none",
				mirrored && "-scale-x-100",
				className,
			)}
			onPointerEnter={() => {
				isPointedAt.current = true;
				move(OPENING);
			}}
			// A drag that crosses the edge stays with the flame until the release.
			onPointerDown={(event) => event.currentTarget.setPointerCapture(event.pointerId)}
			onPointerLeave={() => {
				isPointedAt.current = false;
				move(AFTERGLOW);
			}}
		>
			<img
				className={cn(styles.picture, moves && "invisible")}
				src={stillUrl}
				alt=""
				width={1399}
				height={1484}
			/>
		</div>
	);
}
