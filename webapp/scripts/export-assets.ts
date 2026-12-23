import { execFileSync } from "node:child_process";
import { rmSync } from "node:fs";
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

import { type Browser, chromium, type Page } from "playwright";

const { values } = parseArgs({ options: { only: { type: "string" } } });
if (values.only !== undefined && values.only !== "extension" && values.only !== "figma") {
	throw new Error("Usage: export:assets [--only extension|figma]");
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
const markSvg = await readFile(path.resolve(sourceDirectory, "hephaestus-mark.svg"), "utf8");
const applicationMarkSvg = markSvg.replace(
	'transform="translate(24 20) scale(3.3333)"',
	'transform="translate(14.8 12) scale(4.1)"',
);
if (applicationMarkSvg === markSvg) {
	throw new Error("The application icon crop could not be applied.");
}
const interFont = await readFile(
	new URL(import.meta.resolve("@fontsource-variable/inter/files/inter-latin-wght-normal.woff2")),
);
const FONT_FACE = `@font-face{font-family:Inter;font-style:normal;font-weight:100 900;src:url(data:font/woff2;base64,${interFont.toString("base64")}) format('woff2')}`;
const SIGNAL_BLUE = "#315FDC";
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
		storyId: "site-landing-landinglastseatsection--scene-export",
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
	if (all) {
		await copyFile(
			path.resolve(sourceDirectory, "hephaestus-mark.svg"),
			await output(path.resolve(publicDirectory, "brand/hephaestus-mark.svg")),
		);
	}

	const browser = await chromium.launch();
	try {
		const page = await browser.newPage();

		if (all || values.only === "extension") {
			await exportExtensionAssets(page);
		}
		if (all || values.only === "figma") {
			const captureMark = async (
				target: string,
				size: number,
				opaque = false,
				keepInsideSafeZone = false,
				svg = markSvg,
			): Promise<void> => {
				await page.setViewportSize({ width: size, height: size });
				await page.setContent(
					`<style>*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;background:${opaque ? SIGNAL_BLUE : "transparent"};display:grid;place-items:center}svg{display:block;width:${keepInsideSafeZone ? "80%" : "100%"};height:${keepInsideSafeZone ? "80%" : "100%"}}</style>${svg}`,
				);
				await page.screenshot({ path: await output(target), omitBackground: !opaque });
			};
			await captureMark(path.resolve(docsBrandDirectory, "figma-plugin-icon-128.png"), 128);
			if (!all) {
				return;
			}
			const captureApplicationMark = async (target: string, size: number): Promise<void> =>
				captureMark(target, size, true, false, applicationMarkSvg);

			await captureMark(path.resolve(publicDirectory, "favicon.png"), 64);
			await captureMark(path.resolve(publicDirectory, "apple-touch-icon.png"), 180, true);
			await captureMark(path.resolve(publicDirectory, "icon-192.png"), 192, true);
			await captureMark(path.resolve(publicDirectory, "icon-512.png"), 512, true);
			await captureMark(path.resolve(publicDirectory, "icon-maskable-512.png"), 512, true, true);
			await captureApplicationMark(path.resolve(docsBrandDirectory, "slack-app-icon-512.png"), 512);
			await captureApplicationMark(
				path.resolve(docsBrandDirectory, "external-app-icon-1024.png"),
				1024,
			);
			await captureMark(path.resolve(docsImageDirectory, "favicon.png"), 64);

			const captureLockup = async (target: string, dark: boolean): Promise<void> => {
				await page.setViewportSize({ width: 1240, height: 256 });
				await page.setContent(
					`<style>${FONT_FACE}html,body{margin:0;width:100%;height:100%;font-family:Inter,sans-serif;background:transparent;color:${dark ? "#F8FAFC" : "#17191F"}}main{height:100%;display:flex;align-items:center;gap:56px}.mark{width:256px;height:256px}.name{font-size:144px;font-weight:650;letter-spacing:-4px}</style><main><div class="mark">${markSvg}</div><div class="name">Hephaestus</div></main>`,
				);
				await page.evaluate(async () => document.fonts.ready);
				await page.screenshot({ path: await output(target), omitBackground: true });
			};

			await captureLockup(path.resolve(docsBrandDirectory, "hephaestus-lockup-light.png"), false);
			await captureLockup(path.resolve(docsBrandDirectory, "hephaestus-lockup-dark.png"), true);

			const captureSocialCard = async (
				width: number,
				height: number,
				target: string,
			): Promise<void> => {
				await page.setViewportSize({ width, height });
				await page.setContent(
					`<style>${FONT_FACE}*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;font-family:Inter,sans-serif;background:#fbfcff;color:#17191f}.card{position:relative;isolation:isolate;height:100%;padding:58px 68px;overflow:hidden;background-image:radial-gradient(#315fdc18 1.2px,transparent 1.2px);background-size:22px 22px}.card::before{content:"";position:absolute;z-index:-1;width:520px;height:520px;right:-170px;bottom:-290px;border-radius:50%;background:#315fdc;opacity:.13;filter:blur(72px)}.brand{display:flex;align-items:center;gap:16px}.mark{width:64px;height:64px;flex:none;filter:drop-shadow(0 10px 18px rgb(49 95 220/.18))}.name{font-size:38px;font-weight:720;letter-spacing:-1.5px}.layout{display:grid;grid-template-columns:minmax(0,1fr) 350px;align-items:center;gap:64px;height:430px}.eyebrow{display:inline-flex;border:1px solid #b9cbff;border-radius:999px;padding:8px 14px;font-size:16px;font-weight:600;color:#315fdc;background:#f3f6ff}.headline{margin:20px 0 18px;font-size:58px;font-weight:760;letter-spacing:-3px;line-height:1.02}.cards{display:grid;gap:24px}.feedback{border:1px solid #cad7ff;border-radius:18px;padding:20px 22px;background:#fff;box-shadow:0 18px 44px rgb(32 46 80/.12)}.feedback:first-child{transform:rotate(-2deg)}.feedback:last-child{transform:rotate(2deg)}.practice{font-size:14px;font-weight:650;color:#315fdc}.finding{margin-top:12px;font-size:20px;font-weight:700;line-height:1.25}.detail{margin-top:7px;font-size:15px;line-height:1.35;color:#697386}</style><main class="card"><div class="brand"><div class="mark">${markSvg}</div><div class="name">Hephaestus</div></div><div class="layout"><section><div class="eyebrow">An open-source AI mentor for learning through real project work</div><h1 class="headline">Get better at the work<br>you already do.</h1><div class="detail">Get evidence-backed feedback on pull requests and issues.</div></section><aside class="cards"><div class="feedback"><div class="practice">Define a checkable outcome</div><div class="finding">No acceptance criteria.</div><div class="detail">Which outcome tells everyone the work is done?</div></div><div class="feedback"><div class="practice">Leave specific, actionable review comments</div><div class="finding">Name the doubt.</div><div class="detail">Say what evidence would settle it.</div></div></aside></div></main>`,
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

/** Chrome uses optical toolbar sizes and a padded, circular store icon from the same brand source. */
async function exportExtensionAssets(page: Page): Promise<void> {
	for (const [size, artworkSize] of [
		[16, 16],
		[32, 32],
		[48, 42],
		[128, 112],
	] as const) {
		// Chrome's store guidance gives circular artwork a 112px diameter on a 128px canvas.
		// Toolbar icons need the tighter existing application crop to preserve Hephaestus's face.
		const svg = size <= 32 ? applicationMarkSvg : markSvg;
		await page.setViewportSize({ width: size, height: size });
		await page.setContent(
			`<style>html,body{margin:0;width:100%;height:100%;background:transparent;display:grid;place-items:center}svg{display:block;width:${artworkSize}px;height:${artworkSize}px}</style>${svg}`,
		);
		await page.screenshot({
			path: await output(path.resolve(extensionIconDirectory, `${size}.png`)),
			omitBackground: true,
		});
	}
	await page.setViewportSize({ width: 440, height: 280 });
	await page.setContent(
		`<style>${FONT_FACE}*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;font-family:Inter,sans-serif;background:#234fc4;color:#fff}.card{position:relative;isolation:isolate;height:100%;padding:28px;overflow:hidden;background:linear-gradient(125deg,#315fdc 0%,#244dc0 60%,#193792 100%)}.card::after{content:"";position:absolute;z-index:-1;width:320px;height:320px;right:-170px;top:30px;border:1px solid #ffffff20;border-radius:50%;box-shadow:0 0 0 38px #ffffff05,0 0 0 78px #ffffff04}.brand{display:flex;align-items:center;gap:11px;font-size:20px;font-weight:650;letter-spacing:-.5px}.mark{width:36px;height:36px;flex:none;box-shadow:0 0 0 1px #ffffff40;border-radius:50%}.mark svg{display:block;width:100%;height:100%}h1{margin:27px 0 25px;font-size:32px;line-height:1.13;letter-spacing:-1px;font-weight:700}.sites{display:flex;gap:8px}.site{padding:6px 11px;border:1px solid #ffffff30;border-radius:6px;background:#ffffff0a;font-size:13px;font-weight:550;line-height:18px}</style><main class="card"><div class="brand"><div class="mark">${markSvg}</div><span>Hephaestus</span></div><h1>Practice reviews,<br>in context.</h1><div class="sites"><span class="site">GitHub</span><span class="site">GitLab</span></div></main>`,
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
		const context = canvas.getContext("2d");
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
