// https://github.com/outline/outline/blob/797cab9c9d9536d06c08d2c34d103e1150c535ee/app/components/Avatar/Avatar.tsx
export const avatarSize = {
	small: 16,
	toast: 18,
	medium: 24,
	large: 28,
	xlarge: 32,
	xxlarge: 48,
	upload: 64,
} as const;

// A 24-unit view box also serves the smaller inline glyphs and larger page icons.
export const iconSize = {
	tiny: 12,
	disclosure: 16,
	metadata: 18,
	action: 20,
	inline: 22,
	regular: 24,
	card: 28,
	brand: 32,
	title: 40,
} as const;
export const editorColors = [
	"gray",
	"orange",
	"yellow",
	"green",
	"blue",
	"purple",
	"pink",
	"red",
] as const;
export type EditorColor = (typeof editorColors)[number];
