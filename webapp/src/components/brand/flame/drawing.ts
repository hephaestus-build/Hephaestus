import lightUrl from "./light.webp";

import { HEIGHTS, SAMPLES } from "./form";
import { createProfile, LEAN, PROFILE_ROWS, RISE } from "./movement";
import { fragment, VERTEX } from "./shader";

/** The world is this wide in the square of the figure. */
const WORLD = 3.7;
/** The picture is larger than the square, so that the tip never touches its edge. `HephaestusFlame.module.css` places it. */
export const PICTURE = { side: 0.16, above: 0.4 } as const;
const DOWN = 0.0655;

/** Where it looks: to the reader, a little to the side. */
const GAZE = { x: 0.06375 + LEAN * 0.72, y: 0.0225 + RISE * 0.17 + 0.0042 };
/** Half width, half height and half distance of the eyes, and the height they stand at. */
const EYES = [0.08, 0.137, 0.247, 1.2] as const;
/** A small picture has larger eyes and no grooves, so that they stay clear at 16 pixels. */
const SMALL_EYES = [0.128, 0.205, 0.27, 1.2] as const;

export interface Moment {
	/** Seconds since the start. */
	time: number;
	/** From 0, closed, to 1. */
	open: number;
}

export interface Drawing {
	/** What `Movement.shape` writes into. */
	profile: Float32Array;
	resize: (square: number, ratio: number) => void;
	draw: (moment: Moment, steps: number) => void;
	dispose: () => void;
}

async function loadPicture(source: string): Promise<HTMLImageElement> {
	const picture = new Image();
	picture.src = source;
	await picture.decode();
	return picture;
}

function link(gl: WebGL2RenderingContext, detailed: boolean): WebGLProgram {
	const program = gl.createProgram();
	for (const [type, source] of [
		[gl.VERTEX_SHADER, VERTEX],
		[gl.FRAGMENT_SHADER, fragment(detailed)],
	] as const) {
		const shader = gl.createShader(type);
		if (shader === null) {
			throw new Error("WebGL gave no shader.");
		}
		gl.shaderSource(shader, source);
		gl.compileShader(shader);
		gl.attachShader(program, shader);
	}
	gl.bindAttribLocation(program, 0, "corner");
	gl.linkProgram(program);
	if (gl.getProgramParameter(program, gl.LINK_STATUS) !== true) {
		const logs = gl.getAttachedShaders(program)?.map((shader) => gl.getShaderInfoLog(shader));
		throw new Error(`The flame did not compile: ${logs?.join("\n") ?? ""}`);
	}
	return program;
}

function addTexture(gl: WebGL2RenderingContext, unit: number, wrap: number): void {
	gl.activeTexture(gl.TEXTURE0 + unit);
	gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
	gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, wrap);
	gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
	gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
	gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
}

/** Without a graphics chip, one picture takes longer than a frame and holds up the page. */
function hasGraphicsChip(gl: WebGL2RenderingContext): boolean {
	const info = gl.getExtension("WEBGL_debug_renderer_info");
	return (
		info === null ||
		!/swiftshader|llvmpipe|basic render/iu.test(
			String(gl.getParameter(info.UNMASKED_RENDERER_WEBGL)),
		)
	);
}

interface DrawingOptions {
	/** The simplified figure for small places. */
	small?: boolean;
	/** Refuse a machine that draws without a graphics chip. */
	fast?: boolean;
}

/** Draws the figure into a canvas. It rejects where WebGL 2 is not available. */
export async function createDrawing(
	canvas: HTMLCanvasElement,
	{ small = false, fast = false }: DrawingOptions = {},
): Promise<Drawing> {
	const light = await loadPicture(lightUrl);
	const gl = canvas.getContext("webgl2", {
		antialias: false,
		powerPreference: "low-power",
		failIfMajorPerformanceCaveat: fast,
		preserveDrawingBuffer: !fast,
	});
	if (gl === null || (fast && !hasGraphicsChip(gl))) {
		throw new Error("WebGL 2 with a graphics chip is not available.");
	}
	const program = link(gl, !small);
	gl.useProgram(program);
	const at = (name: string) => gl.getUniformLocation(program, name);
	const frame = at("frame");
	const pixel = at("pixel");
	const gaze = at("gaze");
	const time = at("time");
	const most = at("most");
	gl.uniform4fv(at("eye"), small ? SMALL_EYES : EYES);

	gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
	gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
	gl.enableVertexAttribArray(0);
	gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);

	addTexture(gl, 1, gl.REPEAT);
	gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, light);
	gl.uniform1i(at("light"), 1);
	addTexture(gl, 0, gl.CLAMP_TO_EDGE);
	gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA16F, SAMPLES, PROFILE_ROWS);
	gl.uniform1i(at("profile"), 0);

	const profile = createProfile();
	const left = -WORLD * (0.5 + PICTURE.side);
	const bottom = -WORLD * 0.5 + DOWN;
	let edge = 1;

	/** Only the rectangle that the figure fills is drawn. */
	const bounds = () => {
		let [low, high, top] = [Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY, 0];
		for (const row of [0, 2]) {
			for (const [i, y] of HEIGHTS.entries()) {
				const o = (row * SAMPLES + i) * 4;
				const x = profile[o] ?? 0;
				const width = profile[o + 2] ?? 0;
				if (width > 0) {
					low = Math.min(low, x - width);
					high = Math.max(high, x + width);
					top = Math.max(top, y);
				}
			}
		}
		const margin = 0.13 + (3 * WORLD) / edge;
		const scale = edge / WORLD;
		const x = Math.max(0, Math.floor((low - margin - left) * scale));
		const y = Math.max(0, Math.floor(((-0.42 - 1.439) / 0.98629 - bottom) * scale));
		return {
			x,
			y,
			width: Math.ceil((high + margin - left) * scale) - x,
			height: Math.ceil(((top + margin + 0.12 - 1.439) / 0.98629 - bottom) * scale) - y,
		};
	};

	return {
		profile,
		resize(square, ratio) {
			edge = Math.max(1, Math.round(square * ratio));
			canvas.width = Math.round(edge * (1 + 2 * PICTURE.side));
			canvas.height = Math.round(edge * (1 + PICTURE.above));
			gl.viewport(0, 0, canvas.width, canvas.height);
			gl.uniform4f(frame, left, -left, bottom, WORLD * (0.5 + PICTURE.above) + DOWN);
			gl.uniform1f(pixel, WORLD / edge);
		},
		draw(moment, steps) {
			gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, SAMPLES, PROFILE_ROWS, gl.RGBA, gl.FLOAT, profile);
			gl.uniform3f(gaze, GAZE.x, GAZE.y, 1.027 * moment.open);
			gl.uniform1f(time, moment.time);
			gl.uniform1i(most, steps);
			gl.disable(gl.SCISSOR_TEST);
			gl.clear(gl.COLOR_BUFFER_BIT);
			gl.enable(gl.SCISSOR_TEST);
			const box = bounds();
			gl.scissor(box.x, box.y, box.width, box.height);
			gl.drawArrays(gl.TRIANGLES, 0, 3);
		},
		dispose() {
			gl.getExtension("WEBGL_lose_context")?.loseContext();
		},
	};
}
