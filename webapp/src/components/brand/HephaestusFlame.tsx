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
	 * Lets the reader play with the living flame. The eyes lead the turn toward the pointer.
	 * A press squashes the body. Drag to bend it and release to lift a small flame. It takes no focus
	 * and tells nothing, so a page that sets it loses nothing for a reader without a pointer.
	 */
	interactive?: boolean;
	/** Holds the movement. The page that shows the flame owns the button for it (WCAG 2.2.2). */
	paused?: boolean;
	/**
	 * Says whether the flame can move: `true` when the living flame has taken the place of the still
	 * picture, `false` when the picture is back. `paused` does not change it.
	 */
	onMovingChange?: (canMove: boolean) => void;
	/** The width of the figure. Its height follows. */
	className?: string;
}

/**
 * Hephaestus, large and alive: a calm flame that rises. It belongs only where Hephaestus speaks or is
 * introduced. Everywhere else, `HephaestusMark` stands for it.
 *
 * The still picture shows at once. When the page is idle and the flame is on the screen, the living one
 * takes its place. The picture stays with reduced motion and on a machine that cannot draw the flame.
 * The still picture shows the front, so `yaw` and `pitch` change only the living flame.
 */
export function HephaestusFlame({
	mood = "calm",
	yaw = FRONT_VIEW.yaw,
	pitch = FRONT_VIEW.pitch,
	interactive = false,
	paused = false,
	onMovingChange,
	className,
	...overrides
}: HephaestusFlameProps) {
	const host = useRef<HTMLDivElement>(null);
	const flame = useRef<LivingFlame>(undefined);
	const [moves, setMoves] = useState(false);
	const controls = controlsOf(mood, overrides);
	const show = useEffectEvent((next: LivingFlame | undefined) => {
		flame.current = next;
		next?.hold(paused);
		next?.setControls(controls);
		next?.setView({ yaw, pitch });
		next?.setInteractive(interactive);
		setMoves(next !== undefined);
		onMovingChange?.(next !== undefined);
	});

	useEffect(
		() =>
			host.current === null
				? undefined
				: replaceStill(host.current, {
						className: styles.picture,
						onChange: (next) => show(next),
					}),
		[],
	);

	useEffect(() => {
		flame.current?.hold(paused);
	}, [paused]);

	// A paused frame can be halfway through a reaction. Turning the camera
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

	return (
		<div
			ref={host}
			aria-hidden="true"
			className={cn("relative aspect-square", interactive && "select-none", className)}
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
