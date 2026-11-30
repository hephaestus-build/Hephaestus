import {
	CollapsiblePanel,
	Collapsible as CollapsiblePrimitive,
	CollapsibleTrigger as CollapsibleTriggerPrimitive,
} from "@ui-sdk/react/collapsible";
import type { ComponentProps } from "react";

function Collapsible(props: ComponentProps<typeof CollapsiblePrimitive>) {
	return <CollapsiblePrimitive {...props} />;
}

/** `tabIndex={0}`, which a caller can override, for the reason in `button.tsx`. */
function CollapsibleTrigger({
	tabIndex = 0,
	...props
}: ComponentProps<typeof CollapsibleTriggerPrimitive>) {
	return <CollapsibleTriggerPrimitive tabIndex={tabIndex} {...props} />;
}

function CollapsibleContent(props: ComponentProps<typeof CollapsiblePanel>) {
	return <CollapsiblePanel {...props} />;
}

export { Collapsible, CollapsibleContent, CollapsibleTrigger };
