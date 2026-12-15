import {
	CollapsiblePanel,
	Collapsible as CollapsiblePrimitive,
	CollapsibleTrigger as CollapsibleTriggerPrimitive,
} from "@ui-sdk/react/collapsible";
import type { ComponentProps } from "react";

/**
 * **Use it** for optional details that expand in place below a trigger.
 * **Not for** several related sections that open independently. Use Accordion.
 *
 * The panel content supplies any empty, loading or error message. The trigger can be disabled.
 *
 * Do: label the trigger with the subject, such as “Review details”.
 * Don't: hide the only explanation of an error in a closed panel.
 *
 * [APG disclosure](https://www.w3.org/WAI/ARIA/apg/patterns/disclosure/) · [UI SDK](https://ui-sdk.dev/docs/components/collapsible)
 */
function Collapsible(props: ComponentProps<typeof CollapsiblePrimitive>) {
	return <CollapsiblePrimitive {...props} />;
}

/* `tabIndex={0}`, which a caller can override, for the reason in `button.tsx`. */
/** Toggles the panel and exposes its expanded state. */
function CollapsibleTrigger({
	tabIndex = 0,
	...props
}: ComponentProps<typeof CollapsibleTriggerPrimitive>) {
	return <CollapsibleTriggerPrimitive tabIndex={tabIndex} {...props} />;
}

/** Holds the details that the trigger reveals. */
function CollapsibleContent(props: ComponentProps<typeof CollapsiblePanel>) {
	return <CollapsiblePanel {...props} />;
}

export { Collapsible, CollapsibleContent, CollapsibleTrigger };
