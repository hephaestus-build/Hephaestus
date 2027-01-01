import { cn } from "cn";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import chromeExtensionPromo from "@docs-brand/chrome-extension-promo-440x280.png";
import externalAppIcon from "@docs-brand/external-app-icon-1024.png";
import figmaPluginIcon from "@docs-brand/figma-plugin-icon-128.png";
import githubSocialPreview from "@docs-brand/github-repository-social-preview-1280x640.png";
import lockupDark from "@docs-brand/hephaestus-lockup-dark.png";
import lockupLight from "@docs-brand/hephaestus-lockup-light.png";
import slackAppIcon from "@docs-brand/slack-app-icon-512.png";
import extensionIcon16 from "@extension-icon/16.png";
import extensionIcon32 from "@extension-icon/32.png";
import extensionIcon48 from "@extension-icon/48.png";
import extensionIcon128 from "@extension-icon/128.png";
import type { StoryContext } from "@storybook/react-vite";
import mark from "@/brand/hephaestus-mark.webp";
import figureSmall from "@/brand/hephaestus-small.png";
import figure from "@/brand/hephaestus.png";
import figureWebp from "@/brand/hephaestus.webp";
import appleTouchIcon from "@/public/apple-touch-icon.png";
import favicon from "@/public/favicon.png";
import socialCard from "@/public/hephaestus-social-card.png";
import icon192 from "@/public/icon-192.png";
import icon512 from "@/public/icon-512.png";
import iconMaskable512 from "@/public/icon-maskable-512.png";
import { themeColor } from "@/stories/theme-color";

interface Asset {
	/** The path from the repository root. */
	path: string;
	src: string;
	width: number;
	height: number;
	/** The background that the asset is made for. Without one, the asset shows on the muted background. */
	background?: "light" | "dark";
	/** The circle that Android cuts from a maskable icon. */
	mask?: "circle";
}

interface AssetGridProps {
	assets: readonly Asset[];
	/** `native` shows each asset at its pixel size, `fit` scales it into the column. */
	scale: "native" | "fit";
}

function AssetGrid({ assets, scale }: AssetGridProps) {
	return (
		<div
			className={cn(
				"grid gap-6",
				scale === "fit"
					? "grid-cols-[repeat(auto-fit,minmax(min(100%,20rem),1fr))]"
					: "grid-cols-[repeat(auto-fill,minmax(min(100%,14rem),1fr))]",
			)}
		>
			{assets.map((asset) => (
				<figure key={asset.path} className="flex flex-col gap-2">
					<div
						className={cn(
							"flex min-h-40 items-center justify-center rounded-xl border p-4",
							asset.background === "light" && "light bg-background",
							asset.background === "dark" && "dark bg-background",
							asset.background === undefined && "bg-muted",
						)}
					>
						<img
							src={asset.src}
							alt={asset.path.split("/").at(-1)}
							width={asset.width}
							height={asset.height}
							className={cn(
								scale === "fit" && "h-auto max-h-64 w-full object-contain",
								asset.mask === "circle" && "rounded-full",
							)}
						/>
					</div>
					<figcaption className="flex flex-col text-xs">
						<code className="break-all">{asset.path}</code>
						<span className="text-muted-foreground">
							{asset.width} × {asset.height}
						</span>
					</figcaption>
				</figure>
			))}
		</div>
	);
}

async function expectAssetsLoaded({ canvas }: StoryContext, assets: readonly Asset[]) {
	const images = canvas.getAllByRole("img");
	await expect(images).toHaveLength(assets.length);
	for (const [index, image] of images.entries()) {
		await waitFor(async () => expect(image).toHaveProperty("naturalWidth", assets[index]?.width));
		await expect(image).toHaveProperty("naturalHeight", assets[index]?.height);
	}
}

const meta = preview.meta({
	parameters: {
		docs: {
			description: {
				component: [
					"Each brand picture that the repository ships, with its path and its pixel size.",
					"**Use it** to find the file for a place outside the app, such as a store listing, a profile picture or a README.\n**Not for** the app: use `HephaestusMark`, `HephaestusLogo` or `HephaestusFlame`.",
				].join("\n\n"),
			},
		},
		layout: "padded",
	},
});

const SOURCE_PICTURES = [
	{ path: "webapp/brand/hephaestus.png", src: figure, width: 1399, height: 1484 },
	{ path: "webapp/brand/hephaestus-small.png", src: figureSmall, width: 1399, height: 1484 },
	{ path: "webapp/brand/hephaestus.webp", src: figureWebp, width: 1399, height: 1484 },
	{ path: "webapp/brand/hephaestus-mark.webp", src: mark, width: 192, height: 192 },
] as const satisfies readonly Asset[];

/**
 * The source pictures. `export:assets` renders the two PNG pictures from the flame, and every other
 * brand image from them. `hephaestus-small.png` has larger eyes and no grooves, for the mark, favicon and toolbar icons. `HephaestusFlame` shows `hephaestus.webp`, `HephaestusMark` shows
 * `hephaestus-mark.webp`.
 */
export const SourcePictures = meta.story({
	render: () => <AssetGrid assets={SOURCE_PICTURES} scale="fit" />,
	play: async (context) => {
		await expectAssetsLoaded(context, SOURCE_PICTURES);
		const picture = context.canvas.getByRole<HTMLImageElement>("img", {
			name: "hephaestus.png",
		});
		// The PNG header supplies the dimensions before the browser can draw the pixels.
		await picture.decode();
		const { naturalWidth: width, naturalHeight: height } = picture;
		const pixels = new OffscreenCanvas(width, height).getContext("2d");
		if (!pixels) {
			throw new Error("Cannot read the flame picture.");
		}
		pixels.drawImage(picture, 0, 0);

		// Across the two eyes below the reflections, only the four edges should
		// have colors between the dark eyes and the orange face.
		const eyes = pixels.getImageData(
			Math.round(width * 0.46),
			Math.round(height * 0.72),
			Math.round(width * 0.18),
			1,
		);
		const red = eyes.data.filter((_, i) => i % 4 === 0);
		await expect(red.filter((r) => r < 60).length).toBeGreaterThan(70);
		await expect(red.filter((r) => r > 90 && r < 205).length).toBeLessThanOrEqual(6);

		// The shallow curve across the foot needs partial coverage in most columns.
		const foot = pixels.getImageData(
			Math.round(width * 0.34),
			Math.round(height * 0.8),
			Math.round(width * 0.32),
			Math.floor(height * 0.2),
		);
		const edge = foot.data.filter((alpha, i) => i % 4 === 3 && alpha > 5 && alpha < 250);
		await expect(edge.length).toBeGreaterThan(foot.width * 0.8);
	},
});

const WEB_APP_ICONS = [
	{ path: "webapp/public/favicon.png", src: favicon, width: 64, height: 64 },
	{ path: "webapp/public/apple-touch-icon.png", src: appleTouchIcon, width: 180, height: 180 },
	{ path: "webapp/public/icon-192.png", src: icon192, width: 192, height: 192 },
	{ path: "webapp/public/icon-512.png", src: icon512, width: 512, height: 512 },
	{
		path: "webapp/public/icon-maskable-512.png",
		src: iconMaskable512,
		width: 512,
		height: 512,
		mask: "circle",
	},
] as const satisfies readonly Asset[];

/**
 * The browser tab icon and the icons of the installed web app, from `webapp/public/manifest.json`. The
 * maskable icon shows in the circle that Android cuts from it.
 */
export const WebAppIcons = meta.story({
	render: () => <AssetGrid assets={WEB_APP_ICONS} scale="fit" />,
	play: async (context) => expectAssetsLoaded(context, WEB_APP_ICONS),
});

const EXTENSION_ICONS = [
	{ path: "extension/public/icon/16.png", src: extensionIcon16, width: 16, height: 16 },
	{ path: "extension/public/icon/32.png", src: extensionIcon32, width: 32, height: 32 },
	{ path: "extension/public/icon/48.png", src: extensionIcon48, width: 48, height: 48 },
	{ path: "extension/public/icon/128.png", src: extensionIcon128, width: 128, height: 128 },
] as const satisfies readonly Asset[];

/** The Chrome extension icons, at their pixel size. */
export const ExtensionIcons = meta.story({
	render: () => <AssetGrid assets={EXTENSION_ICONS} scale="native" />,
	play: async (context) => expectAssetsLoaded(context, EXTENSION_ICONS),
});

const INTEGRATION_ICONS = [
	{
		path: "docs/public/img/brand/slack-app-icon-512.png",
		src: slackAppIcon,
		width: 512,
		height: 512,
	},
	{
		path: "docs/public/img/brand/external-app-icon-1024.png",
		src: externalAppIcon,
		width: 1024,
		height: 1024,
	},
	{
		path: "docs/public/img/brand/figma-plugin-icon-128.png",
		src: figmaPluginIcon,
		width: 128,
		height: 128,
	},
] as const satisfies readonly Asset[];

/** The icons of the Slack app, of the GitHub Apps and other external profiles, and of the Figma plugin. */
export const IntegrationIcons = meta.story({
	render: () => <AssetGrid assets={INTEGRATION_ICONS} scale="fit" />,
	play: async (context) => expectAssetsLoaded(context, INTEGRATION_ICONS),
});

const LOCKUPS = [
	{
		path: "docs/public/img/brand/hephaestus-lockup-light.png",
		src: lockupLight,
		width: 1240,
		height: 256,
		background: "light",
	},
	{
		path: "docs/public/img/brand/hephaestus-lockup-dark.png",
		src: lockupDark,
		width: 1240,
		height: 256,
		background: "dark",
	},
] as const satisfies readonly Asset[];

/** The README lockups, each on the background that it is made for. In the app, use `HephaestusLogo`. */
export const Lockups = meta.story({
	render: () => <AssetGrid assets={LOCKUPS} scale="fit" />,
	play: async (context) => expectAssetsLoaded(context, LOCKUPS),
});

const SOCIAL_IMAGES = [
	{ path: "webapp/public/hephaestus-social-card.png", src: socialCard, width: 1200, height: 630 },
	{
		path: "docs/public/img/brand/github-repository-social-preview-1280x640.png",
		src: githubSocialPreview,
		width: 1280,
		height: 640,
	},
	{
		path: "docs/public/img/brand/chrome-extension-promo-440x280.png",
		src: chromeExtensionPromo,
		width: 440,
		height: 280,
	},
] as const satisfies readonly Asset[];

/** The link preview, the GitHub repository social preview and the Chrome Web Store promotional image. */
export const SocialImages = meta.story({
	render: () => <AssetGrid assets={SOCIAL_IMAGES} scale="fit" />,
	play: async (context) => expectAssetsLoaded(context, SOCIAL_IMAGES),
});

/** Ember marks the selected item. Its deeper or lighter step keeps text legible. */
export const BrandColor = meta.story({
	render: () => (
		<div className="grid max-w-3xl overflow-hidden rounded-xl border sm:grid-cols-2">
			{["light", "dark"].map((theme) => (
				<section
					key={theme}
					aria-label={theme}
					className={cn(theme, "space-y-5 bg-background p-6 text-foreground")}
				>
					<h2 className="text-2xl type-display">Ember</h2>
					<div className="h-16 rounded-lg bg-brand" />
					<code>--brand</code>
					<div className="mt-5 flex items-center justify-between rounded-lg bg-highlight-wash p-4">
						<span className="font-semibold text-highlight">Next step</span>
						<code className="text-sm">--highlight</code>
					</div>
				</section>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		for (const theme of ["light", "dark"]) {
			const panel = canvas.getByRole("region", { name: theme });
			const label = panel.querySelector("span");
			await expect(label).toHaveStyle({ color: themeColor(panel, "highlight", "color") });
			await expect(panel.querySelector("div")).toHaveStyle({
				backgroundColor: themeColor(panel, "brand"),
			});
		}
	},
});
