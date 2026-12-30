import preview from "#.storybook/preview";

import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";

const meta = preview.meta({
	component: OutlineCollectionIcon,
	parameters: { layout: "centered" },
});

export const NamedIcon = meta.story({
	args: { icon: "beaker", color: "#0366d6" },
});

export const Emoji = meta.story({
	args: { icon: "📚", color: "#0366d6" },
});

export const CustomEmojiUuid = meta.story({
	args: { icon: "0d1a2f3c-4b5e-4a6d-8f90-1a2b3c4d5e6f", color: "#d73a4a" },
});

export const UnknownName = meta.story({
	args: { icon: "not-a-real-icon-name", color: "#2ea043" },
});

export const NoIcon = meta.story({
	args: { icon: null, color: "#8250df" },
});

export const Initial = meta.story({
	args: { icon: "letter", name: "Engineering", color: "#0366d6" },
});
