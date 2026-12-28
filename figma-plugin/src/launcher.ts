// The FigJam launcher card. Everyone who can open a board can read the synced state of a widget on it, so the card
// keeps none: no feedback, workspace, token, status or review. It reaches Figma's widget API only through `LauncherApi`,
// which has no synced-state hook, and every person sees the same card.

/** The part of Figma's widget API that the card uses (https://developers.figma.com/docs/widgets/api/figma-widget/). */
export interface LauncherApi<E = unknown> {
	/** Called on the widget API, as Figma's JSX does (`figma.widget.h`): the type refuses a detached call. */
	readonly h: (
		this: LauncherApi<E>,
		type: unknown,
		props: Record<string, unknown> | null,
		...children: unknown[]
	) => E;
	readonly AutoLayout: unknown;
	readonly Image: unknown;
	readonly Text: unknown;
	/** Called on the widget API too, the same rule as `h`. */
	readonly useWidgetId: (this: LauncherApi<E>) => string;
}

interface Placed<N> {
	readonly type: string;
	readonly parent: N | null;
}

/** The nearest section that holds the node, if any. A section inside a section is the nearer one. */
export function enclosingSection<N extends Placed<N>>(node: N): N | undefined {
	for (let current = node.parent; current !== null; current = current.parent) {
		if (current.type === "SECTION") {
			return current;
		}
	}
	return undefined;
}

/** The light colours of `webapp/src/styles/theme-tokens.css`; a Figma widget takes hex values only. */
const INK = "#120E0C";
const MUTED = "#6B635E";
const EDGE = "#E4E1DF";
const WASH = "#FFF2E6";

/**
 * The card on the board. A click calls `open` with the widget's node ID. The returned promise keeps the widget running
 * while the panel is open: Figma ends a widget's handler when its promise settles.
 */
export function launcherCard<E>(
	widget: LauncherApi<E>,
	mark: string,
	open: (widgetId: string) => Promise<void>,
): () => E {
	const { AutoLayout, Image, Text } = widget;
	return function LauncherCard() {
		const widgetId = widget.useWidgetId();
		return widget.h(
			AutoLayout,
			{
				name: "Hephaestus",
				direction: "horizontal",
				verticalAlignItems: "center",
				spacing: 12,
				padding: { vertical: 16, horizontal: 20 },
				cornerRadius: 16,
				fill: "#FFFFFF",
				stroke: EDGE,
				strokeWidth: 1,
				hoverStyle: { fill: WASH },
				tooltip: "Open Hephaestus for this section",
				onClick: async () => {
					await open(widgetId);
				},
			},
			widget.h(Image, { src: mark, width: 40, height: 40 }),
			widget.h(
				AutoLayout,
				{ direction: "vertical", spacing: 4 },
				widget.h(
					Text,
					{ fontSize: 18, fontWeight: 600, fill: INK },
					"Get feedback from Hephaestus",
				),
				widget.h(Text, { fontSize: 14, fill: MUTED }, "Opens Hephaestus for this section"),
			),
		);
	};
}
