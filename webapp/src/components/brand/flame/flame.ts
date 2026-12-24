import { createDrawing } from "./drawing";
import { clamp, hash } from "./form";
import { createMovement } from "./movement";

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
	/** Holds the movement, or lets it go on. The picture stays. */
	hold: (held: boolean) => void;
	dispose: () => void;
}

/**
 * Lets the flame rise in `host`, the square of the figure. It draws only while the square is near the
 * screen and the page is visible. It rejects where the still picture has to stay, and calls `onLost`
 * when the graphics chip takes the canvas away.
 */
export async function startFlame(
	host: HTMLElement,
	{ className, onLost }: { className?: string | undefined; onLost: () => void },
): Promise<LivingFlame> {
	const canvas = document.createElement("canvas");
	canvas.className = className ?? "";
	const drawing = await createDrawing(canvas, { fast: true });
	const movement = movementAtStart();
	let isHeld = false;
	let isNear = true;
	let frame = 0;
	let last: number | undefined;
	let time = START;
	let blink = START + 2;
	let quality = 0;
	let square = 0;
	let judged = { frames: 0, spent: 0 };

	const paint = () => {
		movement.shape(drawing.profile);
		const closing = time > blink ? Math.sin(clamp((time - blink) / 0.17) * Math.PI) : 0;
		drawing.draw({ time, open: 1 - 0.9 * closing }, (QUALITY[quality] ?? QUALITY[0]).steps);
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
		if (time > blink + 0.17) {
			blink = time + 3 + 5 * hash(time);
		}
		movement.step(seconds);
		paint();
		judge(gap);
	};
	const update = () => {
		const runs = !isHeld && isNear && square > 0 && !document.hidden;
		if (runs && frame === 0) {
			last = undefined;
			frame = requestAnimationFrame(run);
		} else if (!runs) {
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
			update();
		},
		dispose() {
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
