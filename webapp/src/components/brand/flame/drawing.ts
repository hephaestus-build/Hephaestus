import lightUrl from "./light.webp";
import { FRONT_VIEW, PITCH_RANGE, type FlameView } from "./view";

import { EMBER_FLOATS, MOST_EMBERS, shapeWisp, type Wisp } from "./embers";
import { HEIGHTS, SAMPLES, TOP } from "./form";
import { createProfile, LEAN, LIMB_ROWS, PROFILE_ROWS, RISE, tipOf, WISP_ROW } from "./movement";
import { applyPose, bendAt, type Pose, REST_POSE, widthScale } from "./pose";
import { EMBER_FRAGMENT, EMBER_VERTEX, fragment, VERTEX } from "./shader";

/** The world is this wide in the square of the figure. */
const WORLD = 3.7;
/** The picture is larger than the square, so that the tip never touches its edge. `HephaestusFlame.module.css` places it. */
const PICTURE = { side: 0.16, above: 0.4 } as const;
const DOWN = 0.0655;

/** Where it looks: to the reader, a little to the side. */
const GAZE = { x: 0.06375 + LEAN * 0.72, y: 0.0225 + RISE * 0.17 + 0.0042 };
/** How far the eyes move from `GAZE` when they look to the edge. Further, they leave the face. */
const REACH = { x: 0.15, y: 0.112 } as const;
/** Half width, half height and half distance of the eyes, and the height they stand at. */
const EYES = [0.08, 0.137, 0.247, 1.2] as const;
/** A small picture has larger eyes and no grooves, so that they stay clear at 16 pixels. */
const SMALL_EYES = [0.128, 0.205, 0.27, 1.2] as const;
/** At yaw 0 the body faces a little to the side of the camera, in radians. */
const REST_YAW = -0.037;
export const viewAngle = (degrees: number) => REST_YAW + (degrees * Math.PI) / 180;

export interface Moment {
	/** Seconds since the start. */
	time: number;
	/** From 0, closed, through 1 at rest to 1.4, wide open. */
	open: number;
	/** Eye direction, from -1 to 1 on each axis. 0, 0 is the reader. */
	gaze?: { x: number; y: number };
	/** Multiplier on the heat of the gas. 1 is the calm flame. */
	warmth?: number;
	/** Position on the square, contact light and the height of the third tongue. */
	fire?: { x: number; y: number; touch: number; flare: number };
	/** The free flame and the sparks behind the body. */
	embers?: { points: Float32Array; count: number; wisp: Wisp | undefined };
	/** The front view when it is absent. */
	view?: FlameView;
	/** From 0, round eyes, to 1, happy arcs. */
	squint?: number;
	wink?: number;
	tilt?: number;
	/** The resting pose when it is absent. */
	pose?: Pose;
}

export interface Drawing {
	/** What `Movement.shape` writes into. */
	profile: Float32Array;
	resize: (square: number, ratio: number) => void;
	draw: (moment: Moment, steps: number) => void;
	/** Where the eyes were in the last picture: from the left and from the top of the square, in its widths. */
	eyes: () => { x: number; y: number };
	/** The projected end of a tongue, in the same units as the pointer. */
	tip: (index: number) => { x: number; y: number } | undefined;
	/** Whether the body covered this point of the square in the last picture, in widths of the square. */
	covers: (x: number, y: number) => boolean;
	dispose: () => void;
}

async function loadPicture(source: string): Promise<HTMLImageElement> {
	const picture = new Image();
	picture.src = source;
	await picture.decode();
	return picture;
}

function link(
	gl: WebGL2RenderingContext,
	vertexSource: string,
	fragmentSource: string,
): WebGLProgram {
	const program = gl.createProgram();
	for (const [type, source] of [
		[gl.VERTEX_SHADER, vertexSource],
		[gl.FRAGMENT_SHADER, fragmentSource],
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
	const sparks = link(gl, EMBER_VERTEX, EMBER_FRAGMENT);
	const sparkFrame = gl.getUniformLocation(sparks, "frame");
	const sparkPixel = gl.getUniformLocation(sparks, "pixel");
	const sparkView = gl.getUniformLocation(sparks, "view");
	const sparkShape = gl.createVertexArray();
	gl.bindVertexArray(sparkShape);
	const sparkPoints = gl.createBuffer();
	gl.bindBuffer(gl.ARRAY_BUFFER, sparkPoints);
	gl.bufferData(gl.ARRAY_BUFFER, MOST_EMBERS * EMBER_FLOATS * 4, gl.DYNAMIC_DRAW);
	gl.enableVertexAttribArray(0);
	gl.vertexAttribPointer(0, 3, gl.FLOAT, false, EMBER_FLOATS * 4, 0);
	gl.enableVertexAttribArray(1);
	gl.vertexAttribPointer(1, 2, gl.FLOAT, false, EMBER_FLOATS * 4, 3 * 4);
	gl.enableVertexAttribArray(2);
	gl.vertexAttribPointer(2, 4, gl.FLOAT, false, EMBER_FLOATS * 4, 5 * 4);
	// The flame is premultiplied. Let sparks emerge from behind its silhouette.
	gl.blendFunc(gl.ONE_MINUS_DST_ALPHA, gl.ONE);

	const program = link(gl, VERTEX, fragment(!small));
	gl.useProgram(program);
	const at = (name: string) => gl.getUniformLocation(program, name);
	const frame = at("frame");
	const pixel = at("pixel");
	const gaze = at("gaze");
	const time = at("time");
	const warmth = at("warmth");
	const contact = at("contact");
	const flaring = at("flaring");
	const cap = at("cap");
	const most = at("most");
	const view = at("view");
	const eye = at("eye");
	const squint = at("squint");
	const wink = at("wink");
	const tilt = at("tilt");
	const eyeSize = small ? SMALL_EYES : EYES;

	const flameShape = gl.createVertexArray();
	gl.bindVertexArray(flameShape);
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
	const unposed = createProfile();
	/** The view in radians and the middle of the eyes in the world, as the last picture drew them. */
	let shown = { yaw: REST_YAW, pitch: 0, eyes: { x: 0, y: 0 } };
	const project = (x: number, y: number, z: number) => {
		const { yaw, pitch } = shown;
		const across = x * Math.cos(yaw) + z * Math.sin(yaw);
		const toward = z * Math.cos(yaw) - x * Math.sin(yaw);
		const up = (y - 1.439) * Math.cos(pitch) - toward * Math.sin(pitch);
		const depth = toward * Math.cos(pitch) + (y - 1.439) * Math.sin(pitch);
		const scale = 1 / (WORLD * (1 - depth / 12.333));
		return { x: 0.5 + across * scale, y: 0.5 + DOWN / WORLD - up * scale };
	};
	const left = -WORLD * (0.5 + PICTURE.side);
	const bottom = -WORLD * 0.5 + DOWN;
	let edge = 1;

	/** Only the rectangle that the figure fills is drawn. `yaw` and `pitch` are in radians. */
	const bounds = (yaw: number, pitch: number, hasWisp: boolean) => {
		const [cosYaw, sinYaw, cosPitch, sinPitch] = [
			Math.cos(yaw),
			Math.sin(yaw),
			Math.cos(pitch),
			Math.sin(pitch),
		];
		let [low, high, bottomEdge, topEdge] = [
			Number.POSITIVE_INFINITY,
			Number.NEGATIVE_INFINITY,
			Number.POSITIVE_INFINITY,
			Number.NEGATIVE_INFINITY,
		];
		for (const row of hasWisp ? [...LIMB_ROWS, WISP_ROW] : LIMB_ROWS) {
			for (const [i, y] of HEIGHTS.entries()) {
				const o = (row * SAMPLES + i) * 4;
				const width = profile[o + 2] ?? 0;
				if (width > 0) {
					// Each ring is an ellipse around its center: the shader gives it a depth of at least 0.3 widths.
					const [x, z, depth] = [
						profile[o] ?? 0,
						profile[o + 1] ?? 0,
						Math.max(profile[o + 3] ?? 0, 0.3),
					];
					const across = x * cosYaw + z * sinYaw;
					const toward = z * cosYaw - x * sinYaw;
					const halfAcross = width * Math.hypot(cosYaw, sinYaw * depth);
					const halfToward = width * Math.hypot(sinYaw, cosYaw * depth);
					const up = (y - 1.439) * cosPitch - toward * sinPitch;
					const halfUp = halfToward * Math.abs(sinPitch);
					low = Math.min(low, across - halfAcross);
					high = Math.max(high, across + halfAcross);
					bottomEdge = Math.min(bottomEdge, up - halfUp);
					topEdge = Math.max(topEdge, up + halfUp);
				}
			}
		}
		// The lean of the body and the foot below its first ring stand out of the rings.
		const margin = 0.13 + (3 * WORLD) / edge;
		const scale = edge / WORLD;
		const x = Math.max(0, Math.floor((low - margin - left) * scale));
		const y = Math.max(0, Math.floor((bottomEdge - margin - 0.12 - bottom) * scale));
		return {
			x,
			y,
			width: Math.ceil((high + margin - left) * scale) - x,
			height: Math.ceil((topEdge + margin + 0.12 - bottom) * scale) - y,
		};
	};

	return {
		profile,
		resize(square, ratio) {
			edge = Math.max(1, Math.round(square * ratio));
			canvas.width = Math.round(edge * (1 + 2 * PICTURE.side));
			canvas.height = Math.round(edge * (1 + PICTURE.above));
			gl.viewport(0, 0, canvas.width, canvas.height);
			const picture = [left, -left, bottom, WORLD * (0.5 + PICTURE.above) + DOWN] as const;
			gl.uniform4fv(frame, picture);
			gl.uniform1f(pixel, WORLD / edge);
			gl.useProgram(sparks);
			gl.uniform4fv(sparkFrame, picture);
			gl.uniform1f(sparkPixel, WORLD / edge);
			gl.useProgram(program);
		},
		draw(moment, steps) {
			const pose = moment.pose ?? REST_POSE;
			applyPose(profile, pose, unposed);
			const wisp = moment.embers?.wisp;
			const root = wisp && shapeWisp(profile, wisp);
			gl.uniform2f(cap, root?.bottom ?? 0, root?.radius ?? 0);
			gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, SAMPLES, PROFILE_ROWS, gl.RGBA, gl.FLOAT, profile);
			const direction = moment.gaze ?? { x: 0, y: 0 };
			// The eyes ride on the posed body: up and down with the stretch, sideways with the bend.
			const [halfWidth, halfHeight, halfDistance, height] = eyeSize;
			const wide = widthScale(pose);
			const eyeY = (height + GAZE.y + REACH.y * direction.y) * pose.stretch;
			const eyeX = (GAZE.x + REACH.x * direction.x) * wide + bendAt(eyeY, pose);
			gl.uniform4f(
				eye,
				halfWidth * wide,
				halfHeight / Math.sqrt(wide),
				halfDistance * wide,
				height,
			);
			gl.uniform3f(gaze, eyeX, eyeY - height, 1.027 * moment.open);
			gl.uniform1f(squint, moment.squint ?? 0);
			gl.uniform1f(wink, moment.wink ?? 0);
			gl.uniform1f(tilt, moment.tilt ?? 0);
			gl.uniform1f(time, moment.time);
			gl.uniform1f(warmth, moment.warmth ?? 1);
			const { fire } = moment;
			gl.uniform3f(
				contact,
				((fire?.x ?? 0.5) - 0.5) * WORLD,
				(0.5 - (fire?.y ?? 0.5)) * WORLD + DOWN,
				fire?.touch ?? 0,
			);
			gl.uniform1i(flaring, (fire?.flare ?? 0) > 0 ? 1 : 0);
			gl.uniform1i(most, steps);
			const seen = moment.view ?? FRONT_VIEW;
			const yaw = viewAngle(seen.yaw);
			const pitch =
				(Math.min(PITCH_RANGE.max, Math.max(PITCH_RANGE.min, seen.pitch)) * Math.PI) / 180;
			gl.uniform2f(view, yaw, pitch);
			shown = { yaw, pitch, eyes: { x: 0.169 + eyeX, y: eyeY } };
			gl.disable(gl.SCISSOR_TEST);
			gl.clear(gl.COLOR_BUFFER_BIT);
			gl.enable(gl.SCISSOR_TEST);
			const box = bounds(yaw, pitch, wisp !== undefined);
			gl.scissor(box.x, box.y, box.width, box.height);
			gl.bindVertexArray(flameShape);
			gl.drawArrays(gl.TRIANGLES, 0, 3);
			const count = moment.embers?.count ?? 0;
			if (moment.embers !== undefined && count > 0) {
				gl.disable(gl.SCISSOR_TEST);
				gl.useProgram(sparks);
				gl.uniform2f(sparkView, yaw, pitch);
				gl.bindVertexArray(sparkShape);
				gl.bindBuffer(gl.ARRAY_BUFFER, sparkPoints);
				gl.bufferSubData(gl.ARRAY_BUFFER, 0, moment.embers.points, 0, count * EMBER_FLOATS);
				gl.enable(gl.BLEND);
				gl.drawArrays(gl.POINTS, 0, count);
				gl.disable(gl.BLEND);
				gl.useProgram(program);
			}
		},
		eyes() {
			const { eyes } = shown;
			// Estimate the face depth from the closest profile ring. Project it
			// with the same camera as the shader, including perspective.
			const row = Math.round((eyes.y / TOP) * (SAMPLES - 1)) * 4;
			const radius = profile[row + 2] ?? 0;
			const dx = eyes.x - (profile[row] ?? 0);
			const z =
				(profile[row + 1] ?? 0) +
				(profile[row + 3] ?? 0) * Math.sqrt(Math.max(0, radius ** 2 - dx ** 2));
			return project(eyes.x, eyes.y, z);
		},
		tip(index) {
			const i = tipOf(profile, index);
			if (i < 0) {
				return;
			}
			const o = (index * 2 * SAMPLES + i) * 4;
			return project(profile[o] ?? 0, HEIGHTS[i] ?? 0, profile[o + 1] ?? 0);
		},
		covers(x, y) {
			const { yaw, pitch } = shown;
			const across = (x - 0.5) * WORLD;
			const height = 1.439 + (WORLD * 0.5 + DOWN - y * WORLD) / Math.cos(pitch);
			const i = Math.round((height / TOP) * (SAMPLES - 1));
			if (i < 0 || i >= SAMPLES) {
				return false;
			}
			return LIMB_ROWS.some((row) => {
				const o = (row * SAMPLES + i) * 4;
				const width = profile[o + 2] ?? 0;
				const depth = Math.max(profile[o + 3] ?? 0, 0.3);
				const middle = (profile[o] ?? 0) * Math.cos(yaw) + (profile[o + 1] ?? 0) * Math.sin(yaw);
				return (
					width > 0 &&
					Math.abs(across - middle) < width * Math.hypot(Math.cos(yaw), Math.sin(yaw) * depth)
				);
			});
		},
		dispose() {
			gl.getExtension("WEBGL_lose_context")?.loseContext();
		},
	};
}
