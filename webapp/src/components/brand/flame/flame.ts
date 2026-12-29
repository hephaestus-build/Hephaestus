import { createDrawing, viewAngle } from "./drawing";
import { createEmbers } from "./embers";
import { createExpression, blinkAt } from "./expression";
import { hash } from "./math";
import { type FlameControls, MOODS } from "./moods";
import { createMovement } from "./movement";
import { createPlay, type Reaction } from "./play";
import { createTips, type Tip } from "./tips";
import { FRONT_VIEW, type FlameView } from "./view";

/** The still pictures show this moment, so the living flame starts there and nothing jumps. */
const START = 2.55;
const FRAME = 1 / 60;

/** From the best picture to the cheapest: pixels per CSS pixel, and steps of a ray. */
const QUALITY = [
	{ ratio: 2, steps: 109 },
	{ ratio: 1.5, steps: 95 },
	{ ratio: 1.15, steps: 82 },
] as const;
const SLOW_FRAME = 21.5;
const JUDGED_FRAMES = 45;

function movementAtStart() {
	const movement = createMovement();
	for (let time = 0; time < START; time += FRAME) {
		movement.step(FRAME);
	}
	return movement;
}

/** Draws the moment of the still pictures. The exporter reads it. */
export async function drawStill(
	canvas: HTMLCanvasElement,
	square: number,
	options: { small: boolean },
): Promise<void> {
	const drawing = await createDrawing(canvas, options);
	drawing.resize(square, 1);
	movementAtStart().shape(drawing.profile);
	drawing.draw({ time: START, open: 1 }, QUALITY[0].steps);
}

export interface LivingFlame {
	/** Lets the movement rest as soon as the eyes are open, or go on. The picture stays. */
	hold: (held: boolean) => void;
	/** Eases the flame to new controls. While the flame is held, it takes them at once. */
	setControls: (controls: FlameControls) => void;
	/** Moves the camera at once. */
	setView: (view: FlameView) => void;
	/** Lets the reader play with the flame, or stops it. */
	setInteractive: (interactive: boolean) => void;
	dispose: () => void;
}

/**
 * Lets the flame rise in `host`, the square of the figure. It draws only while the square is near the
 * screen and the page is visible. It rejects where the still picture has to stay, and calls `onLost`
 * when the graphics chip takes the canvas away.
 */
export async function startFlame(
	host: HTMLElement,
	{
		className,
		mirrored = false,
		onLost,
	}: {
		className?: string | undefined;
		/** `host` shows its content the other way round, so a pointer on its left is on the right of the figure. */
		mirrored?: boolean;
		onLost: () => void;
	},
): Promise<LivingFlame> {
	const canvas = document.createElement("canvas");
	canvas.className = className ?? "";
	const drawing = await createDrawing(canvas, { fast: true });
	const movement = movementAtStart();
	const embers = createEmbers();
	let goal: FlameControls = MOODS.calm;
	let shown: FlameControls = MOODS.calm;
	let view: FlameView = FRONT_VIEW;
	/** The time of the gas. It runs at the speed of the flame. */
	let flow = START;
	let isHeld = false;
	let isNear = true;
	let frame = 0;
	let last: number | undefined;
	let time = START;
	let blink = START + 2;
	let quality = 0;
	let square = 0;
	let judged = { frames: 0, spent: 0 };
	let play = createPlay();
	const stir = createTips(Math.random() * 1000);
	let tips: Tip[] | undefined;
	let reaction: Reaction | undefined;
	let place = { x: 0.5, y: 0.5 };
	let owner: number | undefined;
	let express = createExpression();
	/** The last place of the pointer on the page, until the next frame reads it. */
	let pointer: { x: number; y: number } | undefined;

	const yaw = () => view.yaw + (reaction?.turn ?? 0) * shown.attention;
	const paint = () => {
		movement.shape(drawing.profile, reaction?.flare, tips);
		drawing.draw(
			{
				time: flow,
				open: shown.eyeOpenness * blinkAt(time - blink),
				gaze: shown.gaze,
				warmth: shown.warmth,
				...(reaction && { fire: { ...place, touch: reaction.touch, flare: reaction.flare } }),
				squint: shown.squint,
				wink: shown.wink,
				tilt: shown.tilt,
				pose: { stretch: shown.stretch, lean: shown.lean },
				embers: { points: embers.points, count: embers.count(), wisp: embers.wisp },
				view: { yaw: yaw(), pitch: view.pitch },
			},
			(QUALITY[quality] ?? QUALITY[0]).steps,
		);
	};
	const fit = () => {
		if (square > 0) {
			const { ratio } = QUALITY[quality] ?? QUALITY[0];
			drawing.resize(square, Math.min(window.devicePixelRatio, ratio));
			paint();
		}
	};
	/** A machine that cannot keep up gets a cheaper picture of the same figure. */
	const judge = (gap: number) => {
		judged = { frames: judged.frames + 1, spent: judged.spent + gap };
		if (judged.frames < JUDGED_FRAMES) {
			return;
		}
		if (judged.spent / judged.frames > SLOW_FRAME && quality < QUALITY.length - 1) {
			quality += 1;
			fit();
		}
		judged = { frames: 0, spent: 0 };
	};
	const run = (now: number) => {
		frame = requestAnimationFrame(run);
		const gap = last === undefined ? FRAME * 1000 : now - last;
		last = now;
		const seconds = Math.min(0.05, gap / 1000);
		time += seconds;
		if (time > blink + 0.2) {
			blink = time + 3 + 5 * hash(time);
		}
		if (interactive && pointer !== undefined) {
			track(pointer.x, pointer.y);
			pointer = undefined;
		}
		reaction = interactive ? play.step(seconds) : undefined;
		shown = express(goal, seconds, reaction);
		const advance = seconds * shown.speed * (1 + (reaction?.flare ?? 0) * 0.55);
		flow += advance;
		// The tongue spring needs short steps even on a slow frame at double speed.
		const steps = Math.ceil(advance / FRAME);
		for (let i = 0; i < steps; i += 1) {
			movement.step(advance / steps);
		}
		const angle = viewAngle(yaw());
		const crown = stir(seconds, shown.speed, place, drawing.tip, angle, reaction);
		tips = crown.motion;
		if (reaction && reaction.burst > 0) {
			embers.burst(reaction.burst, reaction.wind, angle, crown.source);
		}
		embers.step(seconds, drawing.profile, shown.embers);
		paint();
		judge(gap);
		if (isHeld && blinkAt(time - blink) === 1) {
			update();
		}
	};
	/** A point of the page, in widths of the square from its top left corner. */
	const placeOf = (x: number, y: number) => {
		const box = host.getBoundingClientRect();
		return {
			x: (mirrored ? box.right - x : x - box.left) / box.width,
			y: (y - box.top) / box.width,
		};
	};
	let interactive = false;
	const track = (x: number, y: number) => {
		place = placeOf(x, y);
		const eyes = drawing.eyes();
		const over = drawing.covers(place.x, place.y);
		play.point(place.x - eyes.x, eyes.y - place.y, over, { x: place.x, y: -place.y });
		if (owner === undefined) {
			host.style.cursor = over ? "pointer" : "";
		}
		return over;
	};
	const moved = (event: PointerEvent) => {
		if (frame !== 0 && event.isPrimary && (owner === undefined || event.pointerId === owner)) {
			pointer = { x: event.clientX, y: event.clientY };
		}
	};
	// Listen on the window so a drag can cross the outline. Never take over page scrolling.
	const pressed = (event: PointerEvent) => {
		if (frame === 0 || !event.isPrimary || event.button !== 0 || owner !== undefined) {
			return;
		}
		pointer = undefined;
		if (track(event.clientX, event.clientY)) {
			owner = event.pointerId;
			host.style.cursor = "grabbing";
			play.press();
		}
	};
	const cancelled = () => {
		owner = undefined;
		pointer = undefined;
		play.cancel();
		play.leave();
		host.style.cursor = "";
	};
	const released = (event: PointerEvent) => {
		if (event.pointerId !== owner) {
			return;
		}
		owner = undefined;
		pointer = undefined;
		track(event.clientX, event.clientY);
		play.release();
	};
	const left = (event: PointerEvent) => {
		if (event.relatedTarget !== null || !event.isPrimary) {
			return;
		}
		if (owner === event.pointerId) {
			cancelled();
		} else if (owner === undefined) {
			// A touch ends with pointerout. Keep the release that pointerup queued.
			play.leave();
			pointer = undefined;
			host.style.cursor = "";
		}
	};
	const interrupted = (event: PointerEvent) => {
		if (event.pointerId === owner) {
			cancelled();
		}
	};
	const listeners = [
		["pointermove", moved],
		["pointerdown", pressed],
		["pointerup", released],
		["pointercancel", interrupted],
		["pointerout", left],
	] as const;
	const listen = (on: boolean) => {
		if (on) {
			window.addEventListener("blur", cancelled);
		} else {
			window.removeEventListener("blur", cancelled);
		}
		for (const [type, listener] of listeners) {
			if (on) {
				window.addEventListener(type, listener, { passive: true });
			} else {
				window.removeEventListener(type, listener);
			}
		}
	};

	const update = () => {
		const runs = !isHeld && isNear && square > 0 && !document.hidden;
		if (runs && frame === 0) {
			last = undefined;
			frame = requestAnimationFrame(run);
		} else if (!runs) {
			if (interactive && frame !== 0) {
				cancelled();
			}
			cancelAnimationFrame(frame);
			frame = 0;
		}
	};

	const sizes = new ResizeObserver(([entry]) => {
		const width = entry?.contentRect.width ?? 0;
		if (width !== square) {
			square = width;
			fit();
			update();
		}
	});
	// The tip reaches out of the square.
	const places = new IntersectionObserver(
		([entry]) => {
			isNear = entry?.isIntersecting ?? false;
			update();
		},
		{ rootMargin: "50%" },
	);
	const flame = {
		hold(next: boolean) {
			isHeld = next;
			if (!next) {
				update();
			}
		},
		setControls(controls: FlameControls) {
			goal = controls;
			if (frame === 0 && square > 0) {
				shown = controls;
				express = createExpression(controls);
				paint();
			}
		},
		setInteractive(next: boolean) {
			if (next === interactive) {
				return;
			}
			interactive = next;
			listen(next);
			if (!next) {
				cancelled();
				play = createPlay();
				reaction = undefined;
			}
		},
		setView(next: FlameView) {
			view = next;
			if (frame === 0 && square > 0) {
				paint();
			}
		},
		dispose() {
			flame.setInteractive(false);
			isHeld = true;
			update();
			sizes.disconnect();
			places.disconnect();
			document.removeEventListener("visibilitychange", update);
			canvas.removeEventListener("webglcontextlost", lost);
			drawing.dispose();
			canvas.remove();
		},
	};
	function lost() {
		flame.dispose();
		onLost();
	}
	canvas.addEventListener("webglcontextlost", lost);
	document.addEventListener("visibilitychange", update);
	square = host.clientWidth;
	fit();
	host.append(canvas);
	sizes.observe(host);
	places.observe(host);
	return flame;
}
