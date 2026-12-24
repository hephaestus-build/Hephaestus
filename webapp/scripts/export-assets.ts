import { execFileSync } from "node:child_process";
import { rmSync } from "node:fs";
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

import { type Browser, chromium, type Page } from "playwright";
import { build } from "vite";

const { values } = parseArgs({ options: { only: { type: "string" } } });
const MODES = ["extension", "figma", "figure"];
if (values.only !== undefined && !MODES.includes(values.only)) {
	throw new Error(`Usage: export:assets [--only ${MODES.join("|")}]`);
}
const all = values.only === undefined;

const webappDirectory = path.resolve(import.meta.dirname, "..");
const repositoryDirectory = path.resolve(webappDirectory, "..");
const sourceDirectory = path.resolve(webappDirectory, "brand");
const extensionIconDirectory = path.resolve(webappDirectory, "../extension/public/icon");
const publicDirectory = path.resolve(webappDirectory, "public");
const docsImageDirectory = path.resolve(webappDirectory, "../docs/public/img");
const docsBrandDirectory = path.resolve(docsImageDirectory, "brand");
const readmeImageDirectory = path.resolve(webappDirectory, "../docs/images/readme");
const interFont = await readFile(
	new URL(import.meta.resolve("@fontsource-variable/inter/files/inter-latin-wght-normal.woff2")),
);
const FONT_FACE = `@font-face{font-family:Inter;font-style:normal;font-weight:100 900;src:url(data:font/woff2;base64,${interFont.toString("base64")}) format('woff2')}`;
/** The ground of an icon that must be opaque. The figure brings the color. */
const ICON_GROUND = "#ffffff";
// On this synthetic HTTP origin, MSW uses its in-page fallback for service workers.
const STORYBOOK_ORIGIN = "http://storybook.invalid";

interface ReadmeCapture {
	name: string;
	storyId: string;
	selector: string;
	viewportWidth: number;
	expectedWidth: number;
	/** WebP for an image only the docs site shows; the GitHub README keeps PNG. */
	format: "png" | "webp";
}

const readmeCaptures: ReadmeCapture[] = [
	{
		name: "landing-hero",
		storyId: "site-landing-landingherosection--readme-export",
		selector: '[data-readme-export="landing-hero"]',
		viewportWidth: 1440,
		expectedWidth: 1280,
		format: "png",
	},
	{
		name: "feedback-scene",
		storyId: "site-landing-landingexamplesection--scene-export",
		selector: '[data-readme-export="feedback-scene"]',
		viewportWidth: 1024,
		expectedWidth: 896,
		format: "webp",
	},
];

/**
 * Every output renders into a private staging directory first, and reaches the working tree only once
 * all of them rendered: a failed run leaves the committed assets exactly as they were.
 */
const stagingDirectory = await mkdtemp(path.join(tmpdir(), "hephaestus-assets-"));
// `exit` runs after success, a thrown error, or a handled signal. It removes the staged images and preview.
process.on("exit", () => {
	rmSync(stagingDirectory, { recursive: true, force: true });
});
for (const [signal, code] of [
	["SIGINT", 130],
	["SIGTERM", 143],
] as const) {
	process.once(signal, () => process.exit(code));
}
/** Final path → where this run rendered it. */
const outputs = new Map<string, string>();

/** Where to render `target` now; it is copied to `target` when the whole export succeeded. */
async function output(target: string): Promise<string> {
	const staged = path.join(stagingDirectory, path.relative(repositoryDirectory, target));
	await mkdir(path.dirname(staged), { recursive: true });
	outputs.set(target, staged);
	return staged;
}

await render();
// Generated directories are replaced whole, so a file this run no longer produces does not linger.
if (all) {
	await rm(docsBrandDirectory, { recursive: true, force: true });
	await rm(readmeImageDirectory, { recursive: true, force: true });
}
for (const [target, staged] of outputs) {
	await mkdir(path.dirname(target), { recursive: true });
	await copyFile(staged, target);
}

async function render(): Promise<void> {
	const browser = await chromium.launch();
	try {
		const page = await browser.newPage();
		if (values.only === "figure") {
			await exportFigure(page);
			return;
		}
		const large = await readFigure(page, "hephaestus.png");
		const small = await readFigure(page, "hephaestus-small.png");

		if (all || values.only === "extension") {
			await exportExtensionAssets(page, small);
		}
		if (all || values.only === "figma") {
			await captureIcon(
				page,
				small,
				path.resolve(docsBrandDirectory, "figma-plugin-icon-128.png"),
				{
					size: 128,
					figure: 120,
				},
			);
			if (!all) {
				return;
			}
			await writeFile(
				await output(path.resolve(sourceDirectory, "hephaestus.webp")),
				await encodeWebp(page, await readFile(path.resolve(sourceDirectory, "hephaestus.png"))),
			);
			await writeFile(
				await output(path.resolve(sourceDirectory, "hephaestus-mark.webp")),
				await encodeWebp(page, bytes(await scale(page, small, 192))),
			);

			for (const target of [publicDirectory, docsImageDirectory]) {
				await captureIcon(page, small, path.resolve(target, "favicon.png"), {
					size: 64,
					figure: 64,
				});
			}
			// A profile or an app icon can be cropped to a circle, so the figure keeps clear of the corners.
			for (const [target, size, figure] of [
				[path.resolve(publicDirectory, "apple-touch-icon.png"), 180, 138],
				[path.resolve(publicDirectory, "icon-192.png"), 192, 148],
				[path.resolve(publicDirectory, "icon-512.png"), 512, 394],
				[path.resolve(publicDirectory, "icon-maskable-512.png"), 512, 330],
				[path.resolve(docsBrandDirectory, "slack-app-icon-512.png"), 512, 394],
				[path.resolve(docsBrandDirectory, "external-app-icon-1024.png"), 1024, 760],
			] as const) {
				await captureIcon(page, small, target, { size, figure, opaque: true });
			}

			const lockupFigure = await scale(page, large, 256);
			const captureLockup = async (target: string, dark: boolean): Promise<void> => {
				await page.setViewportSize({ width: 1240, height: 256 });
				await page.setContent(
					`<style>${FONT_FACE}html,body{margin:0;width:100%;height:100%;font-family:Inter,sans-serif;background:transparent;color:${dark ? "#F8FAFC" : "#17191F"}}main{height:100%;display:flex;align-items:center;gap:40px}.mark{width:256px;height:256px}.name{font-size:144px;font-weight:650;letter-spacing:-4px}</style><main><img class="mark" src="${lockupFigure}" alt=""><div class="name">Hephaestus</div></main>`,
				);
				await page.evaluate(async () => document.fonts.ready);
				await page.screenshot({ path: await output(target), omitBackground: true });
			};

			await captureLockup(path.resolve(docsBrandDirectory, "hephaestus-lockup-light.png"), false);
			await captureLockup(path.resolve(docsBrandDirectory, "hephaestus-lockup-dark.png"), true);

			const cardFigure = await scale(page, small, 72);
			const captureSocialCard = async (
				width: number,
				height: number,
				target: string,
			): Promise<void> => {
				await page.setViewportSize({ width, height });
				await page.setContent(
					`<style>${FONT_FACE}*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;font-family:Inter,sans-serif;background:#fbfcff;color:#17191f}.card{position:relative;isolation:isolate;height:100%;padding:58px 68px;overflow:hidden;background-image:radial-gradient(#315fdc18 1.2px,transparent 1.2px);background-size:22px 22px}.card::before{content:"";position:absolute;z-index:-1;width:520px;height:520px;right:-170px;bottom:-290px;border-radius:50%;background:#315fdc;opacity:.13;filter:blur(72px)}.brand{display:flex;align-items:center;gap:16px}.mark{width:72px;height:72px;flex:none}.name{font-size:38px;font-weight:720;letter-spacing:-1.5px}.layout{display:grid;grid-template-columns:minmax(0,1fr) 350px;align-items:center;gap:64px;height:430px}.eyebrow{display:inline-flex;border:1px solid #b9cbff;border-radius:999px;padding:8px 14px;font-size:16px;font-weight:600;color:#315fdc;background:#f3f6ff}.headline{margin:20px 0 18px;font-size:58px;font-weight:760;letter-spacing:-3px;line-height:1.02}.cards{display:grid;gap:24px}.feedback{border:1px solid #cad7ff;border-radius:18px;padding:20px 22px;background:#fff;box-shadow:0 18px 44px rgb(32 46 80/.12)}.feedback:first-child{transform:rotate(-2deg)}.feedback:last-child{transform:rotate(2deg)}.practice{font-size:14px;font-weight:650;color:#315fdc}.finding{margin-top:12px;font-size:20px;font-weight:700;line-height:1.25}.detail{margin-top:7px;font-size:15px;line-height:1.35;color:#697386}</style><main class="card"><div class="brand"><img class="mark" src="${cardFigure}" alt=""><div class="name">Hephaestus</div></div><div class="layout"><section><div class="eyebrow">An open-source AI mentor for learning through real project work</div><h1 class="headline">Get better at the work<br>you already do.</h1><div class="detail">Get evidence-backed feedback on pull requests and issues.</div></section><aside class="cards"><div class="feedback"><div class="practice">Define a checkable outcome</div><div class="finding">No acceptance criteria.</div><div class="detail">Which outcome tells everyone the work is done?</div></div><div class="feedback"><div class="practice">Leave specific, actionable review comments</div><div class="finding">Name the doubt.</div><div class="detail">Say what evidence would settle it.</div></div></aside></div></main>`,
				);
				await page.evaluate(async () => document.fonts.ready);
				await page.screenshot({ path: await output(target) });
			};

			const socialCard = path.resolve(docsImageDirectory, "hephaestus-social-card.png");
			await captureSocialCard(1200, 630, socialCard);
			await copyFile(
				await output(socialCard),
				await output(path.resolve(publicDirectory, "hephaestus-social-card.png")),
			);
			await captureSocialCard(
				1280,
				640,
				path.resolve(docsBrandDirectory, "github-repository-social-preview-1280x640.png"),
			);

			await exportReadmeImages(browser);
		}
	} finally {
		await browser.close();
	}
}

/**
 * Renders the two source pictures from the living flame. The regular export only reads them, because
 * graphics chips round differently. Run it only when the figure itself changes, and look at the result.
 */
async function exportFigure(page: Page): Promise<void> {
	const result = await build({
		configFile: false,
		logLevel: "warn",
		root: webappDirectory,
		build: {
			write: false,
			lib: {
				entry: path.resolve(webappDirectory, "src/components/brand/flame/flame.ts"),
				formats: ["iife"],
				name: "flame",
			},
		},
	});
	const script = (Array.isArray(result) ? result : [result])
		.flatMap((bundle) => ("output" in bundle ? bundle.output : []))
		.find((file) => file.type === "chunk");
	if (script?.type !== "chunk") {
		throw new Error("The flame produced no script.");
	}
	for (const [name, small] of [
		["hephaestus.png", false],
		["hephaestus-small.png", true],
	] as const) {
		await page.setContent("<canvas></canvas>");
		const picture = await page.evaluate<string>(
			`${script.code};(async()=>{const c=document.querySelector("canvas");await flame.drawStill(c,1060,{small:${String(small)}});return c.toDataURL("image/png")})()`,
		);
		await writeFile(await output(path.resolve(sourceDirectory, name)), bytes(picture));
	}
}

function bytes(dataUrl: string): Buffer {
	return Buffer.from(dataUrl.slice(dataUrl.indexOf(",") + 1), "base64");
}

/** A source picture without the empty room around the figure: a square, as a data URL. */
async function readFigure(page: Page, name: string): Promise<string> {
	const source = await readFile(path.resolve(sourceDirectory, name), "base64");
	return page.evaluate(async (base64) => {
		const picture = new Image();
		picture.src = `data:image/png;base64,${base64}`;
		await picture.decode();
		const canvas = document.createElement("canvas");
		canvas.width = picture.width;
		canvas.height = picture.height;
		const context = canvas.getContext("2d", { willReadFrequently: true });
		if (context === null) {
			throw new Error("Chromium gave no 2D canvas context.");
		}
		context.drawImage(picture, 0, 0);
		const { data } = context.getImageData(0, 0, canvas.width, canvas.height);
		let [left, top, right, bottom] = [canvas.width, canvas.height, 0, 0];
		for (let i = 3; i < data.length; i += 4) {
			if ((data[i] ?? 0) > 0) {
				const x = ((i - 3) / 4) % canvas.width;
				const y = Math.floor((i - 3) / 4 / canvas.width);
				left = Math.min(left, x);
				right = Math.max(right, x + 1);
				top = Math.min(top, y);
				bottom = y + 1;
			}
		}
		const side = Math.max(right - left, bottom - top);
		canvas.width = side;
		canvas.height = side;
		context.drawImage(
			picture,
			Math.round((side - left - right) / 2),
			Math.round((side - top - bottom) / 2),
		);
		return canvas.toDataURL("image/png");
	}, source);
}

/**
 * Makes the figure smaller. Each new pixel is the mean of the pixels that it covers, calculated here:
 * the scaling of a browser differs between machines, and CI compares the files byte by byte.
 */
async function scale(page: Page, figure: string, size: number): Promise<string> {
	return page.evaluate(
		async ({ source, target }) => {
			const picture = new Image();
			picture.src = source;
			await picture.decode();
			const canvas = document.createElement("canvas");
			const context = canvas.getContext("2d", { willReadFrequently: true });
			if (context === null) {
				throw new Error("Chromium gave no 2D canvas context.");
			}
			const from = picture.width;
			canvas.width = from;
			canvas.height = from;
			context.drawImage(picture, 0, 0);
			const { data } = context.getImageData(0, 0, from, from);
			const step = from / target;
			const result = new ImageData(target, target);
			/** The part of source line `line` that new line `to` covers. */
			const covers = (line: number, to: number) =>
				Math.min(line + 1, (to + 1) * step) - Math.max(line, to * step);
			const mean = (x: number, y: number) => {
				let [red, green, blue, alpha] = [0, 0, 0, 0];
				for (let v = Math.floor(y * step); v < Math.min(from, (y + 1) * step); v += 1) {
					for (let u = Math.floor(x * step); u < Math.min(from, (x + 1) * step); u += 1) {
						const i = (v * from + u) * 4;
						const weight = (data[i + 3] ?? 0) * covers(v, y) * covers(u, x);
						red += (data[i] ?? 0) * weight;
						green += (data[i + 1] ?? 0) * weight;
						blue += (data[i + 2] ?? 0) * weight;
						alpha += weight;
					}
				}
				const total = Math.max(alpha, 1e-9);
				return [red / total, green / total, blue / total, alpha / (step * step)];
			};
			for (let i = 0; i < target * target; i += 1) {
				result.data.set(mean(i % target, Math.floor(i / target)), i * 4);
			}
			canvas.width = target;
			canvas.height = target;
			context.putImageData(result, 0, 0);
			return canvas.toDataURL("image/png");
		},
		{ source: figure, target: size },
	);
}

async function captureIcon(
	page: Page,
	source: string,
	target: string,
	{ size, figure, opaque = false }: { size: number; figure: number; opaque?: boolean },
): Promise<void> {
	await page.setViewportSize({ width: size, height: size });
	await page.setContent(
		`<style>html,body{margin:0;width:100%;height:100%;background:${opaque ? ICON_GROUND : "transparent"};display:grid;place-items:center}img{display:block}</style><img src="${await scale(page, source, figure)}" alt="">`,
	);
	await page.screenshot({ path: await output(target), omitBackground: !opaque });
}

/** Chrome's store guidance leaves 8px free on each side of a 128px icon. The toolbar sizes use the full width. */
async function exportExtensionAssets(page: Page, small: string): Promise<void> {
	for (const [size, figure] of [
		[16, 16],
		[32, 32],
		[48, 44],
		[128, 112],
	] as const) {
		await captureIcon(page, small, path.resolve(extensionIconDirectory, `${size}.png`), {
			size,
			figure,
		});
	}
	const figure = await scale(page, small, 32);
	await page.setViewportSize({ width: 440, height: 280 });
	await page.setContent(
		`<style>${FONT_FACE}*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;font-family:Inter,sans-serif;background:#234fc4;color:#fff}.card{position:relative;isolation:isolate;height:100%;padding:28px;overflow:hidden;background:linear-gradient(125deg,#315fdc 0%,#244dc0 60%,#193792 100%)}.card::after{content:"";position:absolute;z-index:-1;width:320px;height:320px;right:-170px;top:30px;border:1px solid #ffffff20;border-radius:50%;box-shadow:0 0 0 38px #ffffff05,0 0 0 78px #ffffff04}.brand{display:flex;align-items:center;gap:11px;font-size:20px;font-weight:650;letter-spacing:-.5px}.mark{display:grid;place-items:center;width:42px;height:42px;flex:none;border-radius:50%;background:#fff}h1{margin:27px 0 25px;font-size:32px;line-height:1.13;letter-spacing:-1px;font-weight:700}.sites{display:flex;gap:8px}.site{padding:6px 11px;border:1px solid #ffffff30;border-radius:6px;background:#ffffff0a;font-size:13px;font-weight:550;line-height:18px}</style><main class="card"><div class="brand"><div class="mark"><img src="${figure}" alt=""></div><span>Hephaestus</span></div><h1>Practice reviews,<br>in context.</h1><div class="sites"><span class="site">GitHub</span><span class="site">GitLab</span></div></main>`,
	);
	await page.evaluate(async () => document.fonts.ready);
	await page.screenshot({
		path: await output(path.resolve(docsBrandDirectory, "chrome-extension-promo-440x280.png")),
	});
}

/** Capture the same static Storybook preview that CI builds, without starting a local server. */
async function buildStorybook(): Promise<string> {
	const directory = path.join(stagingDirectory, "storybook");
	const cli = fileURLToPath(import.meta.resolve("storybook/internal/bin/dispatcher"));
	execFileSync(
		process.execPath,
		[cli, "build", "--output-dir", directory, "--preview-only", "--loglevel", "warn"],
		{ cwd: webappDirectory, stdio: "inherit" },
	);
	const index: unknown = JSON.parse(await readFile(path.join(directory, "index.json"), "utf8"));
	const entries =
		index !== null && typeof index === "object" && "entries" in index ? index.entries : undefined;
	for (const { storyId } of readmeCaptures) {
		if (entries === null || typeof entries !== "object" || !Object.hasOwn(entries, storyId)) {
			throw new Error(`Story ${storyId} is not in the Storybook index. Was it renamed?`);
		}
	}
	return directory;
}

async function captureReadmeImage(
	page: Page,
	storybookDirectory: string,
	capture: ReadmeCapture,
	theme: "light" | "dark",
): Promise<void> {
	const globals = encodeURIComponent(`theme:${theme}`);
	await page.route("**/*", async (route) => {
		const url = new URL(route.request().url());
		const filename = path.resolve(storybookDirectory, `.${decodeURIComponent(url.pathname)}`);
		const relative = path.relative(storybookDirectory, filename);
		if (
			url.origin !== STORYBOOK_ORIGIN ||
			relative === ".." ||
			relative.startsWith(`..${path.sep}`)
		) {
			await route.abort();
			return;
		}
		await route.fulfill({ path: filename });
	});
	await page.goto(
		`${STORYBOOK_ORIGIN}/iframe.html?id=${capture.storyId}&viewMode=story&globals=${globals}`,
	);
	// The story mounts after the preview shell loads, so its surface comes first. Then its fonts and
	// eager images: a story has no data to wait for. One bound covers both, so a font that never loads
	// cannot hold the export. Synchronous: Playwright stops polling at the first promise a predicate
	// returns.
	const surface = page.locator(capture.selector);
	await surface.waitFor({ state: "visible" });
	await page.waitForFunction(
		() =>
			document.fonts.status === "loaded" &&
			[...document.images].every((image) => image.complete || image.loading === "lazy"),
		undefined,
		{ timeout: 60_000 },
	);
	await page.addStyleTag({
		content:
			"*,*::before,*::after{animation:none!important;transition:none!important;caret-color:transparent!important}",
	});
	const bounds = await surface.boundingBox();
	if (!bounds || Math.round(bounds.width) !== capture.expectedWidth) {
		throw new Error(
			`${capture.name} export width was ${bounds?.width ?? "missing"}px; expected ${capture.expectedWidth}px.`,
		);
	}
	const target = path.resolve(readmeImageDirectory, `${capture.name}-${theme}.${capture.format}`);
	const png = await surface.screenshot();
	await writeFile(
		await output(target),
		capture.format === "png" ? png : await encodeWebp(page, png),
	);
}

/**
 * Playwright writes only PNG and JPEG, so the same Chromium encodes the WebP, and no image library
 * is needed. JPEG would blur the interface text.
 */
async function encodeWebp(page: Page, png: Buffer): Promise<Buffer> {
	const encoded = await page.evaluate(async (base64) => {
		const source = await fetch(`data:image/png;base64,${base64}`);
		const bitmap = await createImageBitmap(await source.blob());
		const canvas = new OffscreenCanvas(bitmap.width, bitmap.height);
		const context = canvas.getContext("2d", { willReadFrequently: true });
		if (context === null) {
			throw new Error("Chromium gave no 2D canvas context to encode the WebP.");
		}
		context.drawImage(bitmap, 0, 0);
		const webp = await canvas.convertToBlob({ type: "image/webp", quality: 0.9 });
		let binary = "";
		for (const byte of new Uint8Array(await webp.arrayBuffer())) {
			binary += String.fromCodePoint(byte);
		}
		return btoa(binary);
	}, png.toString("base64"));
	return Buffer.from(encoded, "base64");
}

async function exportReadmeImages(activeBrowser: Browser): Promise<void> {
	const directory = await buildStorybook();
	for (const capture of readmeCaptures) {
		for (const theme of ["light", "dark"] as const) {
			const page = await activeBrowser.newPage({
				viewport: { width: capture.viewportWidth, height: 800 },
				deviceScaleFactor: 2,
				colorScheme: theme,
				reducedMotion: "reduce",
			});
			try {
				await captureReadmeImage(page, directory, capture, theme);
			} finally {
				await page.close();
			}
		}
	}
}
