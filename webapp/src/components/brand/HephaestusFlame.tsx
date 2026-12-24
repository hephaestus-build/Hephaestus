import { cn } from "cn";
import { useEffect, useEffectEvent, useRef, useState } from "react";

import stillUrl from "@/brand/hephaestus.webp";
import type { LivingFlame } from "./flame/flame";
import { replaceStill } from "./flame/replace-still";
import styles from "./HephaestusFlame.module.css";

export interface HephaestusFlameProps {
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
 */
export function HephaestusFlame({
	paused = false,
	onMovingChange,
	className,
}: HephaestusFlameProps) {
	const host = useRef<HTMLDivElement>(null);
	const flame = useRef<LivingFlame>(undefined);
	const [moves, setMoves] = useState(false);
	const show = useEffectEvent((next: LivingFlame | undefined) => {
		flame.current = next;
		next?.hold(paused);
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

	return (
		<div ref={host} aria-hidden="true" className={cn("relative aspect-square", className)}>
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
