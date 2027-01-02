import type { ReactNode } from "react";
import type { EditorColor } from "@/integrations/outline/foundations/tokens";

export function Highlight({
	children,
	tone = "yellow",
}: {
	children: ReactNode;
	tone?: EditorColor;
}) {
	return <mark data-editor-color={tone}>{children}</mark>;
}
