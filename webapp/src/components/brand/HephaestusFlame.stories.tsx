import { type PointerEvent, useState } from "react";
import { useArgs, useRef } from "storybook/preview-api";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import type { StoryContext } from "@storybook/react-vite";
import { clamp } from "./flame/math";
import { MOODS } from "./flame/moods";
import { FRONT_VIEW, PITCH_RANGE, type FlameView } from "./flame/view";
import { HephaestusFlame, type HephaestusFlameProps } from "./HephaestusFlame";

const range = (min: number, max: number, step = 0.05) => ({
	control: { type: "range" as const, min, max, step },
});

const meta = preview.meta({
	component: HephaestusFlame,
	parameters: { layout: "centered" },
	args: { className: "w-80", interactive: false },
	argTypes: {
		mood: { control: "inline-radio", options: Object.keys(MOODS) },
		interactive: { control: "boolean" },
		gaze: { control: "object" },
		eyeOpenness: range(0, 1.4),
		squint: range(0, 1),
		wink: range(-1, 1),
		tilt: range(-1, 1),
		lean: range(-0.4, 0.4, 0.01),
		stretch: range(0.78, 1.2, 0.01),
		warmth: range(0, 2),
		speed: range(0, 2),
		attention: range(0, 1),
		embers: range(0, 1),
		yaw: range(-180, 180, 1),
		pitch: range(PITCH_RANGE.min, PITCH_RANGE.max, 0.5),
	},
	// The tip burns above the square of the figure.
	decorators: [(Story) => <div className="px-16 pt-40 pb-4">{Story()}</div>],
});

/** Every story shows the still picture first. Story tests run with reduced motion, so it stays. */
async function expectStillPicture({ canvasElement, canvas }: StoryContext<HephaestusFlameProps>) {
	const picture = canvasElement.querySelector("img");
	await waitFor(async () => expect(picture?.naturalWidth).toBeGreaterThan(0));
	await expect(canvas.queryByRole("img")).not.toBeInTheDocument();
}

/** The living flame replaces the still picture, moves for a moment and rests. Point at it to wake it. */
export const Default = meta.story({ play: expectStillPicture });

/** Faces the text on its left, as on the About page. */
export const Mirrored = meta.story({ args: { mirrored: true }, play: expectStillPicture });

export const DarkBackground = meta.story({
	render: (args) => (
		<div className="dark">
			<div className="rounded-2xl bg-background px-16 pt-40 pb-8">
				<HephaestusFlame {...args} />
			</div>
		</div>
	),
});

/** The eyes open wide and look at the reader, the gas slows. */
export const Listening = meta.story({ args: { mood: "listening" }, play: expectStillPicture });

/** The eyes look up and to the side, the gas slows. */
export const Thinking = meta.story({ args: { mood: "thinking" }, play: expectStillPicture });

/** The eyes look down, the gas burns hotter and faster, a few embers rise. */
export const Working = meta.story({ args: { mood: "working" }, play: expectStillPicture });

/** The flame burns hottest, the eyes become happy arcs, embers rise. */
export const Glad = meta.story({ args: { mood: "glad" }, play: expectStillPicture });

export const Curious = meta.story({ args: { mood: "curious" }, play: expectStillPicture });

export const Surprised = meta.story({ args: { mood: "surprised" }, play: expectStillPicture });

export const Sleepy = meta.story({ args: { mood: "sleepy" }, play: expectStillPicture });

/** Slide the wink through zero to close the other eye. */
export const Wink = meta.story({ args: { wink: 1, tilt: 0.32 }, play: expectStillPicture });

/** Point at the flame and change the mood. The gaze leads and the body follows.
 * A slider overrides one part of the mood. Reset it to follow the mood again.
 */
export const Transitions = meta.story({
	args: { mood: "curious", yaw: 24, pitch: 6, className: "w-96" },
	play: expectStillPicture,
});

/** Adjust one expression from the resting pose. While the flame rests, it takes each value at once. */
export const Expression = meta.story({
	args: { ...MOODS.calm, yaw: 0, pitch: 9.5, className: "w-96" },
	parameters: { controls: { exclude: ["mood"] } },
	play: expectStillPicture,
});

/** The `embers` prop at its maximum overrides the ember rate of the mood. */
export const MaxEmbers = meta.story({ args: { embers: 1 }, play: expectStillPicture });

function PointerTrackingFlame(props: HephaestusFlameProps) {
	const [gaze, setGaze] = useState({ x: 0, y: 0 });
	const track = (event: PointerEvent<HTMLDivElement>) => {
		const box = event.currentTarget.getBoundingClientRect();
		setGaze({
			x: clamp(((event.clientX - box.left) / box.width) * 2 - 1, -1, 1),
			y: clamp(1 - ((event.clientY - box.top) / box.height) * 2, -1, 1),
		});
	};
	return (
		<div
			className="-mx-16 -mt-40 -mb-4 px-16 pt-40 pb-4"
			onPointerMove={track}
			onPointerLeave={() => setGaze({ x: 0, y: 0 })}
		>
			<HephaestusFlame {...props} gaze={gaze} />
		</div>
	);
}

/** The `gaze` prop follows the pointer, and goes back to 0, 0 when the pointer leaves. */
export const PointerTracking = meta.story({
	render: (args) => <PointerTrackingFlame {...args} />,
	play: expectStillPicture,
});

/**
 * Move close and the eyes lead the turn. Stroke the flame slowly, then sweep across it.
 * Tap to lift a small flame from the tip. Hold and pull to one side before you release.
 */
export const Interactive = meta.story({
	args: { interactive: true, className: "w-96 max-w-[68vw]" },
	play: expectStillPicture,
});

export const InteractiveDark = meta.story({ ...Interactive.input, globals: { theme: "dark" } });

/** Point at the flame and watch the tips shed small flames. When it rests, inspect the shape with the yaw and pitch controls. */
export const RisingFlames = meta.story({
	args: { embers: 0.8, yaw: -18, pitch: 6, className: "w-96 max-w-[68vw]" },
	globals: { theme: "dark" },
	play: expectStillPicture,
});

/** Inspect the eyes while the flame follows the pointer. Use the yaw and pitch controls to check the outline. */
export const CloseUp = meta.story({
	args: { interactive: true, className: "w-160" },
	play: expectStillPicture,
});

/** The camera goes round to the right side of the flame. Only the living flame turns. */
export const Side = meta.story({ args: { yaw: 90 }, play: expectStillPicture });

/** The back of the flame, without the eyes. */
export const Back = meta.story({ args: { yaw: 180 }, play: expectStillPicture });

/** The camera looks down on the flame from high above. */
export const FromAbove = meta.story({ args: { pitch: PITCH_RANGE.max }, play: expectStillPicture });

/** Degrees that one pixel of a drag turns the flame. */
const TURN_PER_PIXEL = 0.5;

function DragToTurnFlame(args: HephaestusFlameProps) {
	const [, update] = useArgs<HephaestusFlameProps>();
	const grip = useRef<(FlameView & { x: number; y: number }) | undefined>(undefined);
	const press = (event: PointerEvent<HTMLDivElement>) => {
		event.currentTarget.setPointerCapture(event.pointerId);
		grip.current = {
			x: event.clientX,
			y: event.clientY,
			yaw: args.yaw ?? FRONT_VIEW.yaw,
			pitch: args.pitch ?? FRONT_VIEW.pitch,
		};
	};
	const drag = (event: PointerEvent<HTMLDivElement>) => {
		const start = grip.current;
		if (!start || !event.currentTarget.hasPointerCapture(event.pointerId)) {
			return;
		}
		const yaw = start.yaw + (event.clientX - start.x) * TURN_PER_PIXEL;
		update({
			yaw: yaw - 360 * Math.floor((yaw + 180) / 360),
			pitch: clamp(
				start.pitch + (event.clientY - start.y) * TURN_PER_PIXEL,
				PITCH_RANGE.min,
				PITCH_RANGE.max,
			),
		});
	};
	return (
		<div
			className="-mx-16 -mt-40 -mb-4 cursor-grab touch-none px-16 pt-40 pb-4 select-none active:cursor-grabbing"
			onPointerDown={press}
			onPointerMove={drag}
			onLostPointerCapture={() => {
				grip.current = undefined;
			}}
		>
			<HephaestusFlame {...args} />
		</div>
	);
}

/** Drag sideways to turn the flame, up and down to change the pitch.
 * The Controls panel shows the same angles and lets you set them with the keyboard.
 */
export const DragToTurn = meta.story({
	args: { ...FRONT_VIEW },
	render: DragToTurnFlame,
	play: expectStillPicture,
});

/** Compare the presets at the same camera angle. */
export const AllMoods = meta.story({
	parameters: { layout: "fullscreen", controls: { exclude: ["mood"] } },
	render: (args) => (
		<div className="grid grid-cols-[repeat(auto-fit,minmax(12rem,1fr))] gap-x-8 gap-y-32">
			{Object.entries(MOODS).map(([mood, preset]) => (
				<figure key={mood} className="flex flex-col items-center gap-3">
					<HephaestusFlame {...preset} {...args} className="w-48" />
					<figcaption className="text-sm text-muted-foreground">{mood}</figcaption>
				</figure>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("figure")).toHaveLength(Object.keys(MOODS).length);
	},
});
